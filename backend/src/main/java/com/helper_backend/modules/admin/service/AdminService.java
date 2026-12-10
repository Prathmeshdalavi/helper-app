package com.helper_backend.modules.admin.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.modules.configuration.ConfigurationService;
import com.helper_backend.modules.configuration.SettingCatalog;
import com.helper_backend.common.audit.Audit;
import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.common.storage.FileStore;
import com.helper_backend.common.util.PhoneNumbers;
import com.helper_backend.config.PlatformProperties;
import com.helper_backend.modules.admin.dto.AdminRequests;
import com.helper_backend.modules.booking.service.BookingService;
import com.helper_backend.modules.booking.service.ScheduleRules;
import com.helper_backend.config.RulesProperties;
import com.helper_backend.modules.helper.service.EarningsService;
import com.helper_backend.modules.ledger.LedgerService;
import com.helper_backend.modules.helper.service.ExpertLifeService;
import com.helper_backend.modules.helper.service.ExpertService;
import com.helper_backend.modules.safety.SafetyService;

/**
 * The operations work the apps depend on (someone must approve documents, pay out, answer support).
 * Every call re-checks that the account is still an allowed administrator, and every change is audited.
 */
@Service
@Transactional
public class AdminService {

	private static final int PAGE = 100;

	private final Db db;
	private final Audit audit;
	private final FileStore files;
	private final BookingService bookings;
	private final ExpertService experts;
	private final ExpertLifeService life;
	private final EarningsService earnings;
	private final ScheduleRules schedule;
	private final PlatformProperties props;

	private final RulesProperties business;
	private final LedgerService ledger;

	private final ConfigurationService configuration;
	private final SettingCatalog settings;
	private final SafetyService safety;

	public AdminService(Db db, Audit audit, FileStore files, BookingService bookings, ExpertService experts,
			ExpertLifeService life, EarningsService earnings, ScheduleRules schedule, PlatformProperties props,
			RulesProperties business, LedgerService ledger,
			ConfigurationService configuration, SettingCatalog settings, SafetyService safety) {
		this.safety = safety;
		this.configuration = configuration;
		this.settings = settings;
		this.business = business;
		this.ledger = ledger;
		this.db = db;
		this.audit = audit;
		this.files = files;
		this.bookings = bookings;
		this.experts = experts;
		this.life = life;
		this.earnings = earnings;
		this.schedule = schedule;
		this.props = props;
	}

	/** Removing a number from ADMIN_PHONES takes effect immediately, not at token expiry. */
	public void guard(UUID admin) {
		var row = db.find("SELECT u.phone_e164, a.user_id AS account FROM users u "
				+ "LEFT JOIN admin_accounts a ON a.user_id = u.id AND a.active "
				+ "WHERE u.id = ? AND u.status = 'ACTIVE' AND u.role = 'ADMIN'", admin);
		if (row.isEmpty() || (row.get().uuid("account") == null
				&& !props.admin().phones().contains(PhoneNumbers.toNational(row.get().str("phone_e164"))))) {
			throw new ApiException(ErrorCode.FORBIDDEN, "Administrator access is not available");
		}
	}

	// ---------------------------------------------------------------- experts and KYC

	public List<Map<String, Object>> expertList(UUID admin) {
		guard(admin);
		return db.json("SELECT e.user_id AS \"id\", e.code AS \"expertId\", u.full_name AS \"name\", e.area, e.status, "
				+ "e.online, e.created_at AS \"createdAt\" FROM experts e JOIN users u ON u.id = e.user_id "
				+ "ORDER BY e.created_at DESC LIMIT " + PAGE);
	}

	public List<Map<String, Object>> kycQueue(UUID admin, String status) {
		guard(admin);
		return db.json("SELECT k.expert_id AS \"expertId\", e.code, u.full_name AS \"name\", k.doc_type AS \"type\", "
				+ "k.status, k.updated_at AS \"updatedAt\" FROM kyc_documents k JOIN experts e ON e.user_id = k.expert_id "
				+ "JOIN users u ON u.id = k.expert_id WHERE k.status = ? ORDER BY k.updated_at LIMIT " + PAGE,
				status);
	}

	public FileStore.StoredFile kycFile(UUID admin, UUID expert, String type) {
		guard(admin);
		Db.Row doc = db.require("Document", "SELECT file_id FROM kyc_documents WHERE expert_id = ? AND doc_type = ?",
				expert, type);
		audit.record(admin, "KYC_VIEWED", "expert", expert, type);
		return files.read(doc.uuid("file_id"));
	}

	public FileStore.StoredFile jobPhoto(UUID admin, UUID booking, boolean before) {
		guard(admin);
		Db.Row b = db.require("Booking", "SELECT before_photo_id, after_photo_id FROM bookings WHERE id = ?", booking);
		UUID file = b.uuid(before ? "before_photo_id" : "after_photo_id");
		if (file == null) {
			throw new ApiException(ErrorCode.NOT_FOUND, "Photo not found");
		}
		audit.record(admin, "JOB_PHOTO_VIEWED", "booking", booking, before ? "before" : "after");
		return files.read(file);
	}

	public void decideKyc(UUID admin, UUID expert, String type, AdminRequests.KycDecision req) {
		guard(admin);
		boolean rejected = "rejected".equals(req.status());
		if (rejected && (req.reason() == null || req.reason().isBlank())) {
			throw invalid("reason", "Say why the document was rejected");
		}
		db.require("Expert", "SELECT user_id FROM experts WHERE user_id = ? FOR UPDATE", expert);
		if (db.update("UPDATE kyc_documents SET status = ?, rejection_reason = ?, reviewed_by = ?, reviewed_at = now(), "
				+ "updated_at = now() WHERE expert_id = ? AND doc_type = ?", req.status(),
				rejected ? req.reason().trim() : null, admin, expert, type) == 0) {
			throw new ApiException(ErrorCode.NOT_FOUND, "Document not found");
		}
		if (!experts.verified(expert)) {
			db.update("UPDATE experts SET online = false WHERE user_id = ?", expert);
			db.update("UPDATE job_offers SET status = 'WITHDRAWN' WHERE expert_id = ? AND status = 'PENDING'", expert);
		}
		audit.record(admin, "KYC_" + req.status().toUpperCase(java.util.Locale.ROOT), "expert", expert, type);
	}

	public void expertStatus(UUID admin, UUID expert, String status) {
		guard(admin);
		db.require("Expert", "SELECT user_id FROM experts WHERE user_id = ? FOR UPDATE", expert);
		if ("SUSPENDED".equals(status)) {
			life.takeOffDuty(expert, admin);
		}
		db.update("UPDATE experts SET status = ?, updated_at = now() WHERE user_id = ?", status, expert);
		audit.record(admin, "EXPERT_" + status, "expert", expert, null);
	}

	/** Blocking ends every session; AccountStatusFilter refuses the current access token at once. */
	public void userStatus(UUID admin, UUID user, String status) {
		guard(admin);
		Db.Row target = db.require("Account", "SELECT role, status FROM users WHERE id = ? FOR UPDATE", user);
		if ("DELETED".equals(target.str("status"))) {
			throw new ApiException(ErrorCode.INVALID_STATE, "This account was deleted by its owner");
		}
		if ("ADMIN".equals(target.str("role"))) {
			throw new ApiException(ErrorCode.FORBIDDEN, "Administrators are managed through configuration");
		}
		db.update("UPDATE users SET status = ?, updated_at = now() WHERE id = ?", status, user);
		if ("BLOCKED".equals(status)) {
			db.update("UPDATE refresh_tokens SET revoked_at = now(), updated_at = now() "
					+ "WHERE user_id = ? AND revoked_at IS NULL", user);
			if (db.count("SELECT count(*) FROM experts WHERE user_id = ?", user) > 0) {
				life.takeOffDuty(user, admin);
			}
		}
		audit.record(admin, "USER_" + status, "user", user, null);
	}

	// ---------------------------------------------------------------- bookings

	public List<Map<String, Object>> bookingList(UUID admin, String status) {
		guard(admin);
		return db.json("SELECT b.id, b.code, b.kind, b.status, b.service_title AS \"serviceTitle\", "
				+ "b.start_at AS \"startAt\", b.total_paise AS \"totalPaise\", b.customer_id AS \"customerId\", "
				+ "b.expert_id AS \"expertId\", b.created_at AS \"createdAt\" FROM bookings b "
				+ "WHERE (CAST(? AS text) IS NULL OR b.status = ?) ORDER BY b.created_at DESC LIMIT " + PAGE,
				status, status);
	}

	public Map<String, Object> booking(UUID admin, UUID id) {
		guard(admin);
		Map<String, Object> out = new LinkedHashMap<>(db.require("Booking",
				"SELECT id, code, kind, status, service_title AS \"serviceTitle\", minutes, "
						+ "extra_minutes AS \"extraMinutes\", start_at AS \"startAt\", total_paise AS \"totalPaise\", "
						+ "customer_id AS \"customerId\", expert_id AS \"expertId\" FROM bookings WHERE id = ?", id)
				.toJson());
		out.put("history", db.json("SELECT status, created_at AS \"at\" FROM booking_status_history "
				+ "WHERE booking_id = ? ORDER BY created_at", id));
		return out;
	}

	/** For visits that cannot go ahead: cancels and refunds everything paid for the booking. */
	public Map<String, Object> cancelBooking(UUID admin, UUID id, String reason) {
		guard(admin);
		Db.Row b = db.require("Booking", "SELECT * FROM bookings WHERE id = ? FOR UPDATE", id);
		if (List.of("COMPLETED", "CANCELLED").contains(b.str("status"))) {
			throw new ApiException(ErrorCode.INVALID_STATE, "This booking is already closed");
		}
		boolean paid = !"PENDING_PAYMENT".equals(b.str("status"));
		bookings.cancelLocked(b, admin, 0, paid ? b.num("total_paise") : 0);
		audit.record(admin, "BOOKING_CANCELLED_BY_OPS", "booking", id, reason);
		return booking(admin, id);
	}

	// ---------------------------------------------------------------- expert operations

	public List<Map<String, Object>> leaves(UUID admin, String status) {
		guard(admin);
		return db.json("SELECT l.id, l.expert_id AS \"expertId\", e.code, l.from_date AS \"from\", l.to_date AS \"to\", "
				+ "l.reason, l.status FROM leaves l JOIN experts e ON e.user_id = l.expert_id WHERE l.status = ? "
				+ "ORDER BY l.from_date LIMIT " + PAGE, status);
	}

	public void decideLeave(UUID admin, UUID leave, boolean approved) {
		guard(admin);
		String status = approved ? "APPROVED" : "REJECTED";
		if (db.update("UPDATE leaves SET status = ? WHERE id = ? AND status = 'PENDING'", status, leave) == 0) {
			throw new ApiException(ErrorCode.INVALID_STATE, "This leave request is not waiting for a decision");
		}
		audit.record(admin, "LEAVE_" + status, "leave", leave, null);
	}

	public Map<String, Object> addOvertime(UUID admin, AdminRequests.OvertimeSlot req) {
		guard(admin);
		if (!req.endTime().isAfter(req.startTime())) {
			throw invalid("endTime", "The shift must end after it starts");
		}
		if (req.day().isBefore(schedule.today())) {
			throw invalid("day", "That day has passed");
		}
		UUID id = UUID.randomUUID();
		if (db.update("INSERT INTO overtime_slots (id, day, start_time, end_time, pay_paise, capacity) "
				+ "VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING", id, req.day(), req.startTime(), req.endTime(),
				req.pay() * 100, req.capacity()) == 0) {
			throw new ApiException(ErrorCode.CONFLICT, "That shift already exists");
		}
		audit.record(admin, "OVERTIME_ADDED", "overtime_slot", id, null);
		return Map.of("id", id);
	}

	public Map<String, Object> announce(UUID admin, AdminRequests.Announcement req) {
		guard(admin);
		UUID id = UUID.randomUUID();
		db.update("INSERT INTO announcements (id, kind, title, body) VALUES (?, ?, ?, ?)", id, req.kind(),
				req.title().trim(), req.body().trim());
		audit.record(admin, "ANNOUNCEMENT_ADDED", "announcement", id, null);
		return Map.of("id", id);
	}

	public void saveHospital(UUID admin, AdminRequests.Hospital req) {
		guard(admin);
		db.update("INSERT INTO hospitals (name, area, latitude, longitude) VALUES (?, ?, ?, ?) "
				+ "ON CONFLICT (name, area) DO UPDATE SET latitude = excluded.latitude, longitude = excluded.longitude, "
				+ "active = true", req.name().trim(), req.area().trim(), req.latitude(), req.longitude());
		audit.record(admin, "HOSPITAL_SAVED", "hospital", null, req.name().trim());
	}

	public void saveInsurance(UUID admin, UUID expert, AdminRequests.Insurance req) {
		guard(admin);
		db.require("Expert", "SELECT user_id FROM experts WHERE user_id = ?", expert);
		db.update("INSERT INTO insurance_policies (expert_id, kind, policy_no, plan_name, cover_paise, valid_till) "
				+ "VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (expert_id, kind) DO UPDATE SET policy_no = excluded.policy_no, "
				+ "plan_name = excluded.plan_name, cover_paise = excluded.cover_paise, valid_till = excluded.valid_till",
				expert, req.kind(), req.policyNo().trim(), req.plan().trim(), req.cover() * 100, req.validTill());
		audit.record(admin, "INSURANCE_SAVED", "expert", expert, req.kind());
	}

	// ---------------------------------------------------------------- money

	public void addEarning(UUID admin, UUID expert, AdminRequests.Earning req) {
		guard(admin);
		db.require("Expert", "SELECT user_id FROM experts WHERE user_id = ? FOR UPDATE", expert);
		UUID entry = UUID.randomUUID();
		db.update("INSERT INTO earning_entries (id, expert_id, type, amount_paise, occurred_on) VALUES (?, ?, ?, ?, ?)",
				entry, expert, req.type(), req.amount() * 100, schedule.today());
		ledger.adjusted(entry, expert, req.amount() * 100L, !"CASH_COLLECTED".equals(req.type()));
		audit.record(admin, "EARNING_ADDED", "expert", expert, req.type() + " " + req.amount());
	}

	/**
	 * A weekly payout counts against what is still due, exactly like an early one, so the same money
	 * can never be withdrawn twice.
	 */
	public Map<String, Object> createPayout(UUID admin, UUID expert, int amountRupees) {
		guard(admin);
		UUID id = earnings.weeklyPayout(admin, expert, amountRupees);
		audit.record(admin, "WEEKLY_PAYOUT_CREATED", "payout", id, String.valueOf(amountRupees));
		return Map.of("id", id);
	}

	public List<Map<String, Object>> payouts(UUID admin, String status) {
		guard(admin);
		return db.json("SELECT p.id, p.expert_id AS \"expertId\", e.code, p.amount_paise AS \"amountPaise\", p.kind, "
				+ "p.status, p.paid_on AS \"date\" FROM payouts p JOIN experts e ON e.user_id = p.expert_id "
				+ "WHERE p.status = ? ORDER BY p.created_at LIMIT " + PAGE, status);
	}

	/** The checker step: a second person (never the one who created it) releases the payout. */
	public void approvePayout(UUID admin, UUID payout) {
		guard(admin);
		if (db.count("SELECT count(*) FROM admin_accounts WHERE user_id = ? AND approvals_blocked_until > now()",
				admin) > 0) {
			throw new ApiException(ErrorCode.FORBIDDEN, "A new or reset login cannot approve yet");
		}
		if (db.update("UPDATE payouts SET approved_by = ?, approved_at = now(), updated_at = now() "
				+ "WHERE id = ? AND status = 'processing' AND approved_by IS NULL AND created_by IS DISTINCT FROM ?",
				admin, payout, admin) == 0) {
			throw new ApiException(ErrorCode.INVALID_STATE,
					"Another administrator must approve a processing payout, once");
		}
		audit.record(admin, "PAYOUT_APPROVED", "payout", payout, null);
	}

	/** Records what the bank said. A failed payout puts the money back on the expert's balance. */
	public void payoutStatus(UUID admin, UUID payout, String status) {
		guard(admin);
		Db.Row row = db.require("Payout", "SELECT p.expert_id, p.amount_paise, p.approved_by, a.hold_until "
				+ "FROM payouts p LEFT JOIN payout_accounts a ON a.expert_id = p.expert_id "
				+ "WHERE p.id = ? FOR UPDATE OF p", payout);
		if ("paid".equals(status)) {
			int review = configuration.current().get(settings.payoutReviewPaise);
			boolean large = review > 0 && row.num("amount_paise") >= review;
			if ((business.makerChecker() || large) && row.uuid("approved_by") == null) {
				throw new ApiException(ErrorCode.INVALID_STATE, "This payout has not been approved");
			}
			if (row.time("hold_until") != null && row.time("hold_until").isAfter(java.time.Instant.now())) {
				throw new ApiException(ErrorCode.INVALID_STATE,
						"The payout account changed recently; payment is on hold");
			}
		}
		if (db.update("UPDATE payouts SET status = ?, updated_at = now() WHERE id = ? AND status = 'processing'",
				status, payout) == 0) {
			throw new ApiException(ErrorCode.INVALID_STATE, "This payout is not being processed");
		}
		if ("failed".equals(status)) {
			db.update("DELETE FROM earning_entries WHERE payout_id = ? AND type = 'EARLY_PAYOUT'", payout);
		}
		if ("paid".equals(status)) {
			ledger.payoutPaid(payout, row.uuid("expert_id"), row.num("amount_paise"));
		}
		audit.record(admin, "PAYOUT_" + status.toUpperCase(java.util.Locale.ROOT), "payout", payout, null);
	}

	// ---------------------------------------------------------------- support and safety

	public List<Map<String, Object>> supportThreads(UUID admin) {
		guard(admin);
		return db.json("""
				SELECT m.user_id AS "customerId", u.full_name AS "name", m.sender AS "lastSender",
				       m.body AS "lastMessage", m.created_at AS "lastAt"
				  FROM (SELECT DISTINCT ON (user_id) * FROM support_messages ORDER BY user_id, created_at DESC, id DESC) m
				  JOIN users u ON u.id = m.user_id
				 ORDER BY (m.sender = 'CUSTOMER') DESC, m.created_at DESC LIMIT 100
				""");
	}

	public List<Map<String, Object>> supportThread(UUID admin, UUID customer) {
		guard(admin);
		return db.json("SELECT id, sender, body, created_at AS \"createdAt\" FROM support_messages "
				+ "WHERE user_id = ? ORDER BY created_at, id", customer);
	}

	public List<Map<String, Object>> reply(UUID admin, UUID customer, String body) {
		guard(admin);
		db.require("Conversation", "SELECT id FROM support_messages WHERE user_id = ? LIMIT 1", customer);
		db.update("INSERT INTO support_messages (user_id, sender, body) VALUES (?, 'AGENT', ?)", customer, body.trim());
		audit.record(admin, "SUPPORT_REPLY", "user", customer, null);
		return supportThread(admin, customer);
	}

	public List<Map<String, Object>> safetyEvents(UUID admin) {
		guard(admin);
		return db.json("SELECT s.id, s.expert_id AS \"expertId\", e.code, u.full_name AS \"name\", "
				+ "u.phone_e164 AS \"phone\", s.kind, s.reason, s.booking_id AS \"bookingId\", s.latitude, s.longitude, "
				+ "s.created_at AS \"createdAt\", s.acknowledged_at AS \"acknowledgedAt\", "
				+ "s.escalated_at AS \"escalatedAt\", s.escalation_note AS \"escalationNote\", "
				+ "s.acknowledged_at IS NULL AND s.created_at < now() - make_interval(mins => ?) AS \"overdue\" "
				+ "FROM safety_events s JOIN experts e ON e.user_id = s.expert_id "
				+ "JOIN users u ON u.id = s.expert_id WHERE s.resolved_at IS NULL ORDER BY s.created_at LIMIT " + PAGE,
				configuration.current().get(settings.sosAcknowledgeMinutes));
	}

	public void acknowledgeSafety(UUID admin, UUID id) {
		guard(admin);
		if (db.update("UPDATE safety_events SET acknowledged_at = now(), acknowledged_by = ? "
				+ "WHERE id = ? AND resolved_at IS NULL AND acknowledged_at IS NULL", admin, id) == 0) {
			throw new ApiException(ErrorCode.NOT_FOUND, "Unacknowledged safety event not found");
		}
		audit.record(admin, "SAFETY_ACKNOWLEDGED", "safety_event", id, null);
	}

	/** Records that the alert was passed on. Sending the message itself needs a provider. */
	public void escalateSafety(UUID admin, UUID id, String note) {
		guard(admin);
		if (db.update("UPDATE safety_events SET escalated_at = now(), escalated_by = ?, escalation_note = ?, "
				+ "acknowledged_at = coalesce(acknowledged_at, now()), "
				+ "acknowledged_by = coalesce(acknowledged_by, ?) WHERE id = ? AND resolved_at IS NULL", admin,
				note.trim(), admin, id) == 0) {
			throw new ApiException(ErrorCode.NOT_FOUND, "Open safety event not found");
		}
		audit.record(admin, "SAFETY_ESCALATED", "safety_event", id, note.trim());
	}

	/**
	 * The emergency contacts of the person in trouble, only while their alert is open. Every look is
	 * recorded in the activity log.
	 */
	public Map<String, Object> safetyContacts(UUID admin, UUID id) {
		guard(admin);
		Db.Row event = db.require("Open safety event", "SELECT s.kind, s.reason, s.expert_id, b.customer_id "
				+ "FROM safety_events s LEFT JOIN bookings b ON b.id = s.booking_id "
				+ "WHERE s.id = ? AND s.resolved_at IS NULL AND s.kind IN ('SOS', 'CHECK_IN_ALERT')", id);
		boolean customer = "CHECK_IN_ALERT".equals(event.str("kind")) && "customer".equals(event.str("reason"));
		UUID person = event.uuid(customer ? "customer_id" : "expert_id");
		audit.record(admin, "EMERGENCY_CONTACTS_VIEWED", "safety_event", id, customer ? "customer" : "expert");
		Db.Row who = db.require("Person", "SELECT full_name, phone_e164 FROM users WHERE id = ?", person);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("subject", customer ? "customer" : "expert");
		out.put("name", who.str("full_name"));
		out.put("phone", who.str("phone_e164"));
		out.put("contacts", safety.contacts(person));
		return out;
	}

	public void resolveSafety(UUID admin, UUID id) {
		guard(admin);
		if (db.update("UPDATE safety_events SET resolved_at = now() WHERE id = ? AND resolved_at IS NULL", id) == 0) {
			throw new ApiException(ErrorCode.NOT_FOUND, "Open safety event not found");
		}
		audit.record(admin, "SAFETY_RESOLVED", "safety_event", id, null);
	}

	public List<Map<String, Object>> auditLog(UUID admin) {
		guard(admin);
		return db.json("SELECT id, actor_id AS \"actorId\", action, entity_type AS \"entityType\", "
				+ "entity_id AS \"entityId\", detail, created_at AS \"createdAt\" FROM audit_log "
				+ "ORDER BY id DESC LIMIT " + PAGE);
	}

	private static ApiException invalid(String field, String message) {
		return new ApiException(ErrorCode.VALIDATION_FAILED, "Validation failed", Map.of(field, message));
	}
}
