package com.helper_backend.modules.safety;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.modules.configuration.ConfigurationService;
import com.helper_backend.modules.configuration.SettingCatalog;
import com.helper_backend.modules.ledger.LedgerService;
import com.helper_backend.common.audit.Audit;
import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.common.security.Crypto;
import com.helper_backend.common.provider.Providers;
import com.helper_backend.common.util.PhoneNumbers;
import com.helper_backend.modules.pricing.PricingService;
import com.helper_backend.modules.payment.service.PaymentService;

/** Emergency contacts, blocking, complaints, consent records and masked calls. */
@Service
@Transactional
public class SafetyService {

	private static final int MAX_CONTACTS = 2;

	private final Db db;
	private final Audit audit;
	private final PricingService pricing;
	private final PaymentService payments;
	private final Providers.MaskedCalling calling;
	private final Clock clock;
	private final Crypto crypto;

	private final LedgerService ledger;

	private final ConfigurationService configuration;
	private final SettingCatalog settings;

	public SafetyService(Db db, Audit audit, PricingService pricing, PaymentService payments,
			Providers.MaskedCalling calling, Crypto crypto, Clock clock, LedgerService ledger,
			ConfigurationService configuration, SettingCatalog settings) {
		this.configuration = configuration;
		this.settings = settings;
		this.ledger = ledger;
		this.crypto = crypto;
		this.db = db;
		this.audit = audit;
		this.pricing = pricing;
		this.payments = payments;
		this.calling = calling;
		this.clock = clock;
	}

	public List<Map<String, Object>> contacts(UUID user) {
		return db.rows("SELECT * FROM emergency_contacts WHERE user_id = ? ORDER BY created_at", user).stream()
				.map(r -> {
					Map<String, Object> out = new LinkedHashMap<>();
					out.put("id", r.uuid("id"));
					out.put("name", crypto.reveal(r.str("name_enc"), r.str("name")));
					out.put("phone", PhoneNumbers.toNational(crypto.reveal(r.str("phone_enc"), r.str("phone_e164"))));
					out.put("relation", crypto.reveal(r.str("relation_enc"), r.str("relation")));
					return out;
				}).toList();
	}

	public List<Map<String, Object>> addContact(UUID user, String name, String phone, String relation) {
		db.require("User", "SELECT id FROM users WHERE id = ? FOR UPDATE", user);
		if (db.count("SELECT count(*) FROM emergency_contacts WHERE user_id = ?", user) >= MAX_CONTACTS) {
			throw new ApiException(ErrorCode.INVALID_STATE, "You can keep two emergency contacts");
		}
		// The number is encrypted, so the database cannot spot a repeat; the lock above makes this safe.
		String national = PhoneNumbers.toNational(PhoneNumbers.toE164(phone));
		if (contacts(user).stream().noneMatch(c -> national.equals(c.get("phone")))) {
			db.update("INSERT INTO emergency_contacts (user_id, name_enc, phone_enc, relation_enc) VALUES (?, ?, ?, ?)",
					user, crypto.encryptText(name.trim()), crypto.encryptText(PhoneNumbers.toE164(phone)),
					crypto.encryptText(relation.trim()));
		}
		return contacts(user);
	}

	public void removeContact(UUID user, UUID id) {
		db.update("DELETE FROM emergency_contacts WHERE id = ? AND user_id = ?", id, user);
	}

	/** Only people who have shared a booking can block each other. */
	public void block(UUID user, UUID bookingId, String reason) {
		Db.Row b = participant(user, bookingId);
		UUID other = user.equals(b.uuid("customer_id")) ? b.uuid("expert_id") : b.uuid("customer_id");
		if (other == null) {
			throw new ApiException(ErrorCode.INVALID_STATE, "Nobody is assigned to this booking yet");
		}
		db.update("INSERT INTO user_blocks (blocker_id, blocked_id, reason) VALUES (?, ?, ?) ON CONFLICT DO NOTHING",
				user, other, reason);
		audit.record(user, "USER_BLOCKED", "user", other, null);
	}

	/** The people the caller has blocked, by first name only. */
	public List<Map<String, Object>> blocks(UUID user) {
		return db.json("SELECT x.blocked_id AS \"userId\", split_part(coalesce(u.full_name, ''), ' ', 1) AS \"name\" "
				+ "FROM user_blocks x JOIN users u ON u.id = x.blocked_id WHERE x.blocker_id = ? ORDER BY 2", user);
	}

	public void unblock(UUID user, UUID other) {
		if (db.update("DELETE FROM user_blocks WHERE blocker_id = ? AND blocked_id = ?", user, other) > 0) {
			audit.record(user, "USER_UNBLOCKED", "user", other, null);
		}
	}

	public List<Map<String, Object>> consents(UUID user) {
		return db.json("SELECT document AS \"document\", version AS \"version\" FROM consents WHERE user_id = ?", user);
	}

	public Map<String, Object> complain(UUID user, UUID bookingId, String category, String description) {
		Db.Row b = participant(user, bookingId);
		Instant ended = b.time("completed_at") != null ? b.time("completed_at") : b.time("cancelled_at");
		int window = pricing.terms(b).policy().complaintWindowHours();
		// Safety concerns are accepted at any time.
		if (!"SAFETY".equals(category) && ended != null
				&& ended.plusSeconds(3600L * window).isBefore(clock.instant())) {
			throw new ApiException(ErrorCode.INVALID_STATE,
					"Complaints can be raised within " + window + " hours of the visit");
		}
		UUID id = UUID.randomUUID();
		if (db.update("INSERT INTO complaints (id, booking_id, user_id, category, description) VALUES (?, ?, ?, ?, ?) "
				+ "ON CONFLICT DO NOTHING", id, bookingId, user, category, description.trim()) == 0) {
			throw new ApiException(ErrorCode.CONFLICT, "You have already raised this");
		}
		audit.record(user, "COMPLAINT_RAISED", "complaint", id, category);
		return Map.of("id", id, "status", "OPEN");
	}

	public List<Map<String, Object>> openComplaints() {
		return db.json("SELECT id AS \"id\", booking_id AS \"bookingId\", user_id AS \"userId\", category AS \"category\", "
				+ "description AS \"description\", created_at AS \"createdAt\" FROM complaints WHERE status = 'OPEN' "
				+ "ORDER BY created_at LIMIT 100");
	}

	/** An investigated outcome; a refund, if any, goes back to the original payment, once. */
	public void resolve(UUID admin, UUID id, boolean upheld, String resolution, int refundRupees) {
		Db.Row c = db.require("Complaint", "SELECT * FROM complaints WHERE id = ? FOR UPDATE", id);
		if (!"OPEN".equals(c.str("status"))) {
			throw new ApiException(ErrorCode.INVALID_STATE, "This complaint is already closed");
		}
		if (refundRupees > 0) {
			if (!upheld) {
				throw new ApiException(ErrorCode.INVALID_STATE, "A rejected complaint carries no refund");
			}
			Db.Row payment = db.require("Payment", "SELECT * FROM payments WHERE booking_id = ? AND purpose = 'BOOKING' "
					+ "AND status = 'SUCCEEDED' FOR UPDATE", c.uuid("booking_id"));
			if (refundRupees * 100L > payment.num("amount_paise")
					|| db.count("SELECT count(*) FROM refunds WHERE payment_id = ?", payment.uuid("id")) > 0) {
				throw new ApiException(ErrorCode.INVALID_STATE, "That refund is not possible for this payment");
			}
			if (db.count("SELECT count(*) FROM bookings WHERE id = ? AND status IN ('COMPLETED', 'CANCELLED')",
					c.uuid("booking_id")) == 0) {
				throw new ApiException(ErrorCode.INVALID_STATE,
						"Refund a visit after it ends; cancel the booking to refund it now");
			}
			int limit = configuration.current().get(settings.refundApprovalLimitPaise);
			if (limit > 0 && refundRupees * 100L > limit && db.count("SELECT count(*) FROM admin_accounts "
					+ "WHERE user_id = ? AND admin_role NOT IN ('SUPER_ADMIN', 'FINANCE')", admin) > 0) {
				throw new ApiException(ErrorCode.FORBIDDEN,
						"Refunds above " + limit / 100 + " rupees need a super administrator");
			}
			ledger.goodwill(payment.uuid("id"), payment.uuid("user_id"), c.uuid("booking_id"), refundRupees * 100L);
			payments.refund(payment, refundRupees * 100, "Refund after a complaint");
		}
		db.update("UPDATE complaints SET status = ?, resolution = ?, resolved_by = ?, resolved_at = now() WHERE id = ?",
				upheld ? "RESOLVED" : "REJECTED", resolution, admin, id);
		audit.record(admin, "COMPLAINT_CLOSED", "complaint", id, "refund=" + refundRupees);
	}

	public void consent(UUID user, String document, String version) {
		db.update("INSERT INTO consents (user_id, document, version) VALUES (?, ?, ?) ON CONFLICT DO NOTHING", user,
				document, version);
	}

	/** Connects the two sides of a live visit without showing either number. */
	public Map<String, Object> call(UUID user, UUID bookingId) {
		Db.Row b = participant(user, bookingId);
		if (!List.of("ASSIGNED", "ARRIVED", "IN_PROGRESS").contains(b.str("status"))) {
			throw new ApiException(ErrorCode.INVALID_STATE, "Calls are open only during a visit");
		}
		UUID other = user.equals(b.uuid("customer_id")) ? b.uuid("expert_id") : b.uuid("customer_id");
		Providers.Delivery call = calling.connect(bookingId, user, other);
		if (!call.accepted()) {
			throw new ApiException(ErrorCode.INVALID_STATE, "Calling is not available yet");
		}
		audit.record(user, "CALL_REQUESTED", "booking", bookingId, call.simulated() ? "simulated" : null);
		return Map.of("reference", call.reference(), "simulated", call.simulated());
	}

	private Db.Row participant(UUID user, UUID bookingId) {
		return db.require("Booking", "SELECT * FROM bookings WHERE id = ? AND (customer_id = ? OR expert_id = ?)",
				bookingId, user, user);
	}
}
