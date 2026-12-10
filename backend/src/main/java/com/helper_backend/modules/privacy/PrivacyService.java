package com.helper_backend.modules.privacy;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.common.audit.Audit;
import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.common.security.Crypto;
import com.helper_backend.common.util.PhoneNumbers;
import com.helper_backend.modules.auth.domain.OtpChallenge;
import com.helper_backend.modules.auth.service.OtpService;
import com.helper_backend.modules.auth.service.RateLimiter;

/**
 * A person's copy of their data, and deletion of their account. Deletion removes or blanks personal
 * details but keeps what money, tax, safety and legal records depend on. How long those are kept is a
 * business and legal decision that is still open, so nothing retained here is purged automatically.
 */
@Service
@Transactional
public class PrivacyService {

	static final String RETAINED_FOR_ALL = "bookings (without address), payments, refunds, wallet and ledger "
			+ "entries, receipts, coupon use, complaints, safety events, incidents and their evidence, consents, "
			+ "audit log";
	static final String RETAINED_FOR_EXPERTS = "; identity documents, onboarding checks, job photos, earnings, "
			+ "payouts and insurance";

	private final Db db;
	private final Crypto crypto;
	private final Audit audit;
	private final OtpService otp;
	private final RateLimiter limiter;
	private final SecureRandom random = new SecureRandom();

	public PrivacyService(Db db, Crypto crypto, Audit audit, OtpService otp, RateLimiter limiter) {
		this.db = db;
		this.crypto = crypto;
		this.audit = audit;
		this.otp = otp;
		this.limiter = limiter;
	}

	/** Only the caller's own data; other people appear as ids, never with their contact details. */
	public Map<String, Object> export(UUID user) {
		limiter.hit("export", user.toString(), 5, Duration.ofDays(1));
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("account", one("SELECT id, phone_e164 AS \"phone\", full_name AS \"name\", email, gender, status, "
				+ "terms_accepted_at AS \"termsAcceptedAt\", created_at AS \"createdAt\" FROM users WHERE id = ?", user));
		out.put("consents", list("SELECT document, version, accepted_at FROM consents WHERE user_id = ?", user));
		out.put("addresses", list("SELECT label, line1, line2, latitude, longitude, deleted_at, created_at "
				+ "FROM addresses WHERE user_id = ?", user));
		out.put("emergencyContacts", db.rows("SELECT * FROM emergency_contacts WHERE user_id = ?", user).stream()
				.map(r -> person(r)).toList());
		out.put("bookings", list("SELECT code, service_title, kind, status, start_at, minutes, total_paise, "
				+ "address_label, address_line1, address_line2, created_at, completed_at, cancelled_at "
				+ "FROM bookings WHERE customer_id = ? ORDER BY created_at", user));
		out.put("jobs", list("SELECT code, service_title, status, start_at, minutes, expert_pay_paise, completed_at "
				+ "FROM bookings WHERE expert_id = ? ORDER BY created_at", user));
		out.put("payments", list("SELECT purpose, amount_paise, method_label, status, created_at FROM payments "
				+ "WHERE user_id = ? ORDER BY created_at", user));
		out.put("refunds", list("SELECT amount_paise, destination, status, created_at FROM refunds "
				+ "WHERE user_id = ? ORDER BY created_at", user));
		out.put("wallet", one("SELECT cash_paise, bonus_paise FROM wallets WHERE user_id = ?", user));
		out.put("walletEntries", list("SELECT title, detail, amount_paise, created_at FROM wallet_entries "
				+ "WHERE user_id = ? ORDER BY created_at", user));
		out.put("receipts", list("SELECT r.number, r.issued_at, r.snapshot::text AS snapshot FROM receipts r "
				+ "JOIN bookings b ON b.id = r.booking_id WHERE b.customer_id = ? ORDER BY r.issued_at", user));
		out.put("supportMessages", list("SELECT sender, body, created_at FROM support_messages WHERE user_id = ? "
				+ "ORDER BY created_at", user));
		out.put("complaints", list("SELECT category, description, status, resolution, created_at FROM complaints "
				+ "WHERE user_id = ? ORDER BY created_at", user));
		out.put("chatMessagesSent", list("SELECT booking_id, body, created_at FROM chat_messages WHERE sender_id = ? "
				+ "ORDER BY id", user));
		out.put("notifications", list("SELECT type, title, body, created_at FROM notifications WHERE user_id = ? "
				+ "ORDER BY created_at", user));
		out.put("favouriteExperts", list("SELECT expert_id, created_at FROM favourite_experts WHERE customer_id = ?",
				user));
		if (db.count("SELECT count(*) FROM experts WHERE user_id = ?", user) > 0) {
			out.put("expert", expertData(user));
		}
		audit.record(user, "DATA_EXPORTED", "user", user, null);
		return out;
	}

	private Map<String, Object> expertData(UUID user) {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("profile", one("SELECT code, area, language, status, latitude, longitude, created_at FROM experts "
				+ "WHERE user_id = ?", user));
		out.put("skills", list("SELECT skill FROM expert_skills WHERE expert_id = ?", user));
		out.put("documents", list("SELECT doc_type, status, rejection_reason, reviewed_at FROM kyc_documents "
				+ "WHERE expert_id = ?", user));
		out.put("dateOfBirth", db.find("SELECT date_of_birth::text AS plain, date_of_birth_enc FROM expert_onboarding "
				+ "WHERE expert_id = ?", user)
				.map(r -> crypto.reveal(r.str("date_of_birth_enc"), r.str("plain"))).orElse(null));
		out.put("references", db.rows("SELECT * FROM expert_references WHERE expert_id = ?", user).stream()
				.map(r -> person(r)).toList());
		out.put("nominee", db.find("SELECT * FROM nominees WHERE expert_id = ?", user)
				.map(r -> Map.of("name", crypto.reveal(r.str("name_enc"), r.str("name")), "relation", r.str("relation")))
				.orElse(null));
		out.put("payoutDestination", one("SELECT kind, masked, updated_at FROM payout_accounts WHERE expert_id = ?",
				user));
		out.put("earnings", list("SELECT type, amount_paise, occurred_on FROM earning_entries WHERE expert_id = ? "
				+ "ORDER BY occurred_on", user));
		out.put("payouts", list("SELECT amount_paise, kind, status, paid_on FROM payouts WHERE expert_id = ? "
				+ "ORDER BY created_at", user));
		out.put("leaves", list("SELECT from_date, to_date, reason, status FROM leaves WHERE expert_id = ?", user));
		out.put("attendance", list("SELECT day, present FROM attendance WHERE expert_id = ? ORDER BY day", user));
		out.put("safetyEvents", list("SELECT kind, reason, latitude, longitude, created_at FROM safety_events "
				+ "WHERE expert_id = ? ORDER BY created_at", user));
		out.put("locationHistory", list("SELECT latitude, longitude, recorded_at FROM location_history "
				+ "WHERE expert_id = ? ORDER BY recorded_at", user));
		out.put("referrals", list("SELECT name, status, created_at FROM expert_referrals WHERE expert_id = ?", user));
		out.put("insurance", list("SELECT kind, policy_no, plan_name, cover_paise, valid_till FROM insurance_policies "
				+ "WHERE expert_id = ?", user));
		return out;
	}

	/** What has to be settled first. An empty list means the account can be deleted now. */
	@Transactional(readOnly = true)
	public List<String> blockers(UUID user) {
		List<String> out = new ArrayList<>();
		check(out, "OPEN_BOOKING", "SELECT count(*) FROM bookings WHERE (customer_id = ? OR expert_id = ?) "
				+ "AND status NOT IN ('COMPLETED', 'CANCELLED')", user, user);
		check(out, "WALLET_BALANCE", "SELECT count(*) FROM wallets WHERE user_id = ? "
				+ "AND (cash_paise <> 0 OR bonus_paise <> 0)", user);
		check(out, "PAYMENT_IN_PROGRESS", "SELECT count(*) FROM payments WHERE user_id = ? AND status = 'PENDING'", user);
		check(out, "REFUND_IN_PROGRESS", "SELECT count(*) FROM refunds WHERE user_id = ? AND status = 'PENDING'", user);
		check(out, "UNPAID_EARNINGS", "SELECT count(*) FROM earning_entries WHERE expert_id = ? AND payout_id IS NULL",
				user);
		check(out, "PAYOUT_IN_PROGRESS", "SELECT count(*) FROM payouts WHERE expert_id = ? AND status = 'processing'",
				user);
		check(out, "OPEN_COMPLAINT", "SELECT count(*) FROM complaints c LEFT JOIN bookings b ON b.id = c.booking_id "
				+ "WHERE c.status = 'OPEN' AND (c.user_id = ? OR b.customer_id = ? OR b.expert_id = ?)", user, user, user);
		check(out, "OPEN_SAFETY_CASE", "SELECT count(*) FROM safety_events s LEFT JOIN bookings b ON b.id = s.booking_id "
				+ "WHERE s.resolved_at IS NULL AND (s.expert_id = ? OR b.customer_id = ?)", user, user);
		check(out, "OPEN_INCIDENT", "SELECT count(*) FROM booking_incidents i JOIN bookings b ON b.id = i.booking_id "
				+ "WHERE i.resolved_at IS NULL AND (i.expert_id = ? OR b.customer_id = ?)", user, user);
		return out;
	}

	private void check(List<String> out, String name, String sql, Object... args) {
		if (db.count(sql, args) > 0) {
			out.add(name);
		}
	}

	/** Needs a fresh code sent to the account's own number, so a borrowed phone session is not enough. */
	@Transactional(noRollbackFor = ApiException.class)
	public Map<String, Object> delete(UUID user, String code) {
		limiter.hit("delete-account", user.toString(), 10, Duration.ofHours(1));
		Db.Row account = db.require("Account", "SELECT phone_e164, role FROM users WHERE id = ? AND status = 'ACTIVE' "
				+ "FOR UPDATE", user);
		if ("ADMIN".equals(account.str("role"))) {
			throw new ApiException(ErrorCode.FORBIDDEN, "Administrators are managed through configuration");
		}
		String phone = account.str("phone_e164");
		OtpChallenge challenge = otp.verifyCode(phone, code);
		List<String> open = blockers(user);
		if (!open.isEmpty()) {
			throw new ApiException(ErrorCode.INVALID_STATE,
					"Settle these before deleting your account: " + String.join(", ", open));
		}
		otp.consume(challenge);
		boolean expert = db.count("SELECT count(*) FROM experts WHERE user_id = ?", user) > 0;

		for (String sql : List.of(
				"DELETE FROM refresh_tokens WHERE user_id = ?",
				"DELETE FROM device_tokens WHERE user_id = ?",
				"DELETE FROM emergency_contacts WHERE user_id = ?",
				"DELETE FROM addresses WHERE user_id = ?",
				"DELETE FROM notifications WHERE user_id = ?",
				"DELETE FROM notification_preferences WHERE user_id = ?",
				"DELETE FROM idempotency_keys WHERE user_id = ?",
				"DELETE FROM zone_waitlist WHERE user_id = ?",
				"DELETE FROM trip_shares WHERE created_by = ?",
				"DELETE FROM support_messages WHERE user_id = ?",
				"DELETE FROM sms_outbox WHERE created_by = ?",
				"DELETE FROM location_history WHERE expert_id = ?",
				"DELETE FROM expert_skills WHERE expert_id = ?",
				"DELETE FROM nominees WHERE expert_id = ?",
				"DELETE FROM expert_references WHERE expert_id = ?",
				"DELETE FROM expert_referrals WHERE expert_id = ?",
				"DELETE FROM payout_accounts WHERE expert_id = ?",
				"UPDATE chat_messages SET body = '[removed]' WHERE sender_id = ?",
				"UPDATE bookings SET address_label = 'Removed', address_line1 = 'Removed', "
						+ "address_line2 = 'Removed', latitude = NULL, longitude = NULL WHERE customer_id = ?",
				"UPDATE experts SET area = NULL, online = false, latitude = NULL, longitude = NULL, "
						+ "location_at = NULL, status = 'SUSPENDED', updated_at = now() WHERE user_id = ?")) {
			db.update(sql, user);
		}
		db.update("DELETE FROM favourite_experts WHERE customer_id = ? OR expert_id = ?", user, user);
		// Spent sign-in codes for the number are removed by the daily auth cleanup.

		// The number is freed, so it can open a new, unconnected account later.
		byte[] marker = new byte[8];
		random.nextBytes(marker);
		db.update("UPDATE users SET phone_e164 = ?, full_name = 'Deleted user', email = NULL, gender = NULL, "
				+ "status = 'DELETED', updated_at = now() WHERE id = ?",
				"x" + HexFormat.of().formatHex(marker).substring(0, 15), user);
		String retained = RETAINED_FOR_ALL + (expert ? RETAINED_FOR_EXPERTS : "");
		db.update("INSERT INTO account_deletions (user_id, retained) VALUES (?, ?)", user, retained);
		audit.record(user, "ACCOUNT_DELETED", "user", user, null);
		return Map.of("deleted", true, "retained", retained);
	}

	private Map<String, Object> person(Db.Row r) {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("name", crypto.reveal(r.str("name_enc"), r.str("name")));
		out.put("phone", PhoneNumbers.toNational(crypto.reveal(r.str("phone_enc"), r.str("phone_e164"))));
		out.put("relation", crypto.reveal(r.str("relation_enc"), r.str("relation")));
		return out;
	}

	private List<Map<String, Object>> list(String sql, Object... args) {
		return db.json(sql, args);
	}

	private Map<String, Object> one(String sql, Object... args) {
		return db.find(sql, args).map(Db.Row::toJson).orElse(null);
	}
}
