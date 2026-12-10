package com.helper_backend.modules.helper.service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.modules.ledger.LedgerService;
import com.helper_backend.common.audit.Audit;
import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.common.security.Crypto;
import com.helper_backend.common.util.PhoneNumbers;
import com.helper_backend.modules.auth.service.RateLimiter;
import com.helper_backend.modules.booking.service.BookingLog;
import com.helper_backend.modules.booking.service.ScheduleRules;
import com.helper_backend.modules.helper.domain.ExpertLevel;
import com.helper_backend.modules.helper.dto.ExpertRequests;
import com.helper_backend.modules.configuration.ConfigSnapshot;
import com.helper_backend.modules.configuration.ConfigurationService;
import com.helper_backend.modules.configuration.SettingCatalog;

/** Shifts, safety, rewards, shop, training, referrals, benefits, updates and ratings. */
@Service
@Transactional
public class ExpertLifeService {

	private static final Logger log = LoggerFactory.getLogger(ExpertLifeService.class);
	private static final String CARE_LEAVE = "Period leave";

	private final Db db;
	private final ExpertService experts;
	private final EarningsService earnings;
	private final ScheduleRules schedule;
	private final BookingLog bookingLog;
	private final RateLimiter limiter;
	private final Audit audit;

	private final Crypto crypto;

	private final ConfigurationService configuration;
	private final SettingCatalog settings;

	private final LedgerService ledger;

	public ExpertLifeService(Db db, ExpertService experts, EarningsService earnings, ScheduleRules schedule,
			BookingLog bookingLog, RateLimiter limiter, Audit audit, Crypto crypto,
			ConfigurationService configuration, SettingCatalog settings, LedgerService ledger) {
		this.ledger = ledger;
		this.configuration = configuration;
		this.settings = settings;
		this.crypto = crypto;
		this.db = db;
		this.experts = experts;
		this.earnings = earnings;
		this.schedule = schedule;
		this.bookingLog = bookingLog;
		this.limiter = limiter;
		this.audit = audit;
	}

	// ---------------------------------------------------------------- shifts

	public Map<String, Object> shifts(UUID expert) {
		experts.require(expert, false);
		LocalDate today = schedule.today();
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("tomorrowPresent", db.find("SELECT present FROM attendance WHERE expert_id = ? AND day = ?", expert,
				today.plusDays(1)).map(r -> r.bool("present")).orElse(null));
		out.put("attendance", db.json("SELECT day AS \"date\", present FROM attendance WHERE expert_id = ? "
				+ "AND day > ? ORDER BY day DESC", expert, today.minusDays(62)));
		out.put("workedDays", db.rows("SELECT DISTINCT occurred_on FROM earning_entries WHERE expert_id = ? "
				+ "AND type = 'JOB' AND occurred_on > ? ORDER BY occurred_on", expert, today.minusDays(62))
				.stream().map(r -> r.date("occurred_on")).toList());
		out.put("leaves", db.json("SELECT id, from_date AS \"date\", to_date AS \"until\", reason, "
				+ "status = 'APPROVED' AS \"approved\", status FROM leaves WHERE expert_id = ? ORDER BY from_date DESC "
				+ "LIMIT 100", expert));
		out.put("careLeavePerMonth", 1);
		out.put("careLeaveUsed", careLeaveUsed(expert, today));
		out.put("loggedOutEarly", db.count("SELECT count(*) FROM safety_events WHERE expert_id = ? "
				+ "AND kind = 'EMERGENCY_LOGOUT' AND created_at >= ?", expert,
				today.atStartOfDay(schedule.zone()).toInstant()) > 0);
		return out;
	}

	public Map<String, Object> markTomorrow(UUID expert, boolean present) {
		experts.require(expert, true);
		db.update("INSERT INTO attendance (expert_id, day, present) VALUES (?, ?, ?) ON CONFLICT (expert_id, day) "
				+ "DO UPDATE SET present = excluded.present, updated_at = now()", expert, schedule.today().plusDays(1),
				present);
		return shifts(expert);
	}

	public Map<String, Object> applyLeave(UUID expert, ExpertRequests.Leave req) {
		experts.require(expert, true);
		LocalDate today = schedule.today();
		if (req.to().isBefore(req.from())) {
			throw invalid("to", "The end date is before the start date");
		}
		if (req.from().isBefore(today) || req.to().isAfter(today.plusDays(180))
				|| ChronoUnit.DAYS.between(req.from(), req.to()) > 30) {
			throw invalid("from", "Pick up to 31 days within the next six months");
		}
		if (db.count("SELECT count(*) FROM leaves WHERE expert_id = ? AND status <> 'REJECTED' "
				+ "AND from_date <= ? AND to_date >= ?", expert, req.to(), req.from()) > 0) {
			throw new ApiException(ErrorCode.CONFLICT, "You already have leave on those days");
		}
		boolean care = CARE_LEAVE.equals(req.reason());
		if (care && !req.from().equals(req.to())) {
			throw invalid("to", "Period leave is one day at a time");
		}
		if (care && careLeaveUsed(expert, req.from()) >= 1) {
			throw new ApiException(ErrorCode.CONFLICT, "Period leave for that month is used");
		}
		db.update("INSERT INTO leaves (expert_id, from_date, to_date, reason, status) VALUES (?, ?, ?, ?, ?)", expert,
				req.from(), req.to(), req.reason(), care ? "APPROVED" : "PENDING");
		return shifts(expert);
	}

	private long careLeaveUsed(UUID expert, LocalDate month) {
		YearMonth ym = YearMonth.from(month);
		return db.count("SELECT count(*) FROM leaves WHERE expert_id = ? AND reason = ? AND status <> 'REJECTED' "
				+ "AND from_date BETWEEN ? AND ?", expert, CARE_LEAVE, ym.atDay(1), ym.atEndOfMonth());
	}

	public List<Map<String, Object>> overtime(UUID expert) {
		experts.require(expert, false);
		return db.json("""
				SELECT s.id, s.day AS "date", s.start_time AS "startTime", s.end_time AS "endTime",
				       s.pay_paise AS "payPaise",
				       EXISTS (SELECT 1 FROM overtime_claims c WHERE c.slot_id = s.id AND c.expert_id = ?) AS "taken",
				       (SELECT count(*) FROM overtime_claims c WHERE c.slot_id = s.id) >= s.capacity AS "full"
				  FROM overtime_slots s WHERE s.day > ? ORDER BY s.day, s.start_time LIMIT 50
				""", expert, schedule.today().minusDays(1));
	}

	public List<Map<String, Object>> takeOvertime(UUID expert, UUID slot, boolean take) {
		experts.require(expert, true);
		Db.Row s = db.require("Shift", "SELECT * FROM overtime_slots WHERE id = ? FOR UPDATE", slot);
		var startsAt = s.date("day").atTime((java.time.LocalTime) s.get("start_time")).atZone(schedule.zone())
				.toInstant();
		if (!startsAt.isAfter(java.time.Instant.now())) {
			throw new ApiException(ErrorCode.INVALID_STATE, "That shift has already started");
		}
		if (take) {
			boolean mine = db.count("SELECT count(*) FROM overtime_claims WHERE slot_id = ? AND expert_id = ?", slot,
					expert) > 0;
			if (!mine && db.count("SELECT count(*) FROM overtime_claims WHERE slot_id = ?", slot) >= s.num("capacity")) {
				throw new ApiException(ErrorCode.SLOT_UNAVAILABLE, "That shift is full");
			}
			db.update("INSERT INTO overtime_claims (slot_id, expert_id) VALUES (?, ?) ON CONFLICT DO NOTHING", slot,
					expert);
		} else {
			db.update("DELETE FROM overtime_claims WHERE slot_id = ? AND expert_id = ?", slot, expert);
		}
		return overtime(expert);
	}

	// ---------------------------------------------------------------- safety

	/** Ends the shift. A visit not yet started goes back to dispatch; a running one is flagged. */
	public Map<String, Object> emergencyLogout(UUID expert, String reason) {
		experts.require(expert, true);
		UUID booking = takeOffDuty(expert, expert);
		db.update("INSERT INTO safety_events (expert_id, kind, reason, booking_id) VALUES (?, 'EMERGENCY_LOGOUT', ?, ?)",
				expert, reason, booking);
		audit.record(expert, "EMERGENCY_LOGOUT", "expert", expert, reason);
		return shifts(expert);
	}

	/**
	 * Offline, no pending offer, and an unstarted visit released for someone else.
	 * @return the booking the expert was on, if any.
	 */
	public UUID takeOffDuty(UUID expert, UUID actor) {
		UUID booking = null;
		var live = db.find("SELECT id, status FROM bookings WHERE expert_id = ? "
				+ "AND status IN ('ASSIGNED', 'ARRIVED', 'IN_PROGRESS') FOR UPDATE", expert);
		if (live.isPresent()) {
			booking = live.get().uuid("id");
			if (!"IN_PROGRESS".equals(live.get().str("status"))) {
				db.update("UPDATE bookings SET status = 'CONFIRMED', expert_id = NULL, expert_pay_paise = NULL, "
						+ "assigned_at = NULL, arrived_at = NULL, preferred_expert_id = NULL, before_photo_id = NULL, "
						+ "updated_at = now() WHERE id = ?", booking);
				bookingLog.status(booking, "CONFIRMED", actor);
			}
		}
		db.update("UPDATE job_offers SET status = 'WITHDRAWN' WHERE expert_id = ? AND status = 'PENDING'", expert);
		db.update("UPDATE experts SET online = false, updated_at = now() WHERE user_id = ?", expert);
		return booking;
	}

	/** Dialling happens on the phone; the server records the alert for the support team. */
	public Map<String, Object> sos(UUID expert, ExpertRequests.Sos req) {
		experts.require(expert, false);
		limiter.hit("sos", expert.toString(), 30, Duration.ofHours(1));
		UUID booking = db.find("SELECT id FROM bookings WHERE expert_id = ? "
				+ "AND status IN ('ASSIGNED', 'ARRIVED', 'IN_PROGRESS')", expert).map(r -> r.uuid("id")).orElse(null);
		UUID id = UUID.randomUUID();
		db.update("INSERT INTO safety_events (id, expert_id, kind, booking_id, latitude, longitude) "
				+ "VALUES (?, ?, 'SOS', ?, ?, ?)", id, expert, booking, req.latitude(), req.longitude());
		audit.record(expert, "SOS", "safety_event", id, null);
		log.error("SOS raised: safety event {}", id);
		// Recorded for the safety desk. Nobody is messaged until a provider is connected, and the app says so.
		return Map.of("id", id, "recorded", true, "alertDelivery", "NOT_CONFIGURED");
	}

	// ---------------------------------------------------------------- rewards and ratings

	public Map<String, Object> coins(UUID expert, YearMonth month) {
		experts.require(expert, false);
		YearMonth ym = month == null ? YearMonth.from(schedule.today()) : month;
		Map<LocalDate, Map<String, Object>> days = new LinkedHashMap<>();
		db.rows("SELECT earned_on, source, sum(coins) AS coins FROM coin_entries WHERE expert_id = ? "
				+ "AND earned_on BETWEEN ? AND ? GROUP BY earned_on, source ORDER BY earned_on", expert, ym.atDay(1),
				ym.atEndOfMonth())
				.forEach(r -> days.computeIfAbsent(r.date("earned_on"), d -> new LinkedHashMap<>())
						.put(r.str("source"), r.num("coins")));
		long total = experts.coins(expert);
		ExpertLevel level = experts.levelFor(total);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("total", total);
		out.put("level", level.label);
		out.put("nextLevel", level.next() == null ? null : level.next().label);
		out.put("coinsToNext", level.next() == null ? 0
				: experts.coinsNeeded(configuration.current(), level.next()) - total);
		out.put("month", ym.toString());
		out.put("days", days.entrySet().stream()
				.map(e -> Map.of("date", e.getKey(), "sources", e.getValue())).toList());
		return out;
	}

	/** This month and the three before it, built from real customer ratings. */
	public List<Map<String, Object>> ratings(UUID expert) {
		experts.require(expert, false);
		List<Map<String, Object>> out = new ArrayList<>();
		for (int back = 0; back < 4; back++) {
			YearMonth ym = YearMonth.from(schedule.today()).minusMonths(back);
			int[] counts = new int[5];
			db.rows("SELECT r.stars, count(*) AS n FROM booking_ratings r JOIN bookings b ON b.id = r.booking_id "
					+ "WHERE b.expert_id = ? AND r.created_at >= ? AND r.created_at < ? GROUP BY r.stars", expert,
					ym.atDay(1).atStartOfDay(schedule.zone()).toInstant(),
					ym.plusMonths(1).atDay(1).atStartOfDay(schedule.zone()).toInstant())
					.forEach(r -> counts[5 - r.num("stars")] = r.num("n"));
			boolean anyLow = counts[2] + counts[3] + counts[4] > 0;
			out.add(Map.of("month", ym.toString(), "counts", counts, "loved", List.of(),
					"advice", anyLow ? "Ask which areas matter most before you begin."
							: "You are doing well. Show the customer your work before you leave."));
		}
		return out;
	}

	// ---------------------------------------------------------------- shop and training

	public List<Map<String, Object>> shop(UUID expert) {
		experts.require(expert, false);
		return db.json("SELECT i.id, i.section, i.name, i.about, i.price_paise AS \"pricePaise\", i.sold_out AS \"soldOut\", "
				+ "EXISTS (SELECT 1 FROM shop_orders o WHERE o.item_id = i.id AND o.expert_id = ?) AS \"ordered\" "
				+ "FROM shop_items i ORDER BY i.display_order", expert);
	}

	/** The cost comes out of the next payout, so it cannot exceed what is still due. */
	public List<Map<String, Object>> order(UUID expert, String itemId) {
		experts.require(expert, true);
		Db.Row item = db.require("Item", "SELECT * FROM shop_items WHERE id = ?", itemId);
		if (item.bool("sold_out")) {
			throw new ApiException(ErrorCode.INVALID_STATE, "That item is sold out");
		}
		if (item.num("price_paise") > earnings.remainingPaise(expert)) {
			throw new ApiException(ErrorCode.INSUFFICIENT_BALANCE, "This costs more than your waiting pay");
		}
		if (db.update("INSERT INTO shop_orders (expert_id, item_id, price_paise) VALUES (?, ?, ?) ON CONFLICT DO NOTHING",
				expert, itemId, item.num("price_paise")) == 0) {
			throw new ApiException(ErrorCode.CONFLICT, "You already ordered this");
		}
		UUID entry = UUID.randomUUID();
		db.update("INSERT INTO earning_entries (id, expert_id, type, amount_paise, occurred_on) "
				+ "VALUES (?, ?, 'PRODUCT_COST', ?, ?)", entry, expert, item.num("price_paise"), schedule.today());
		ledger.adjusted(entry, expert, item.num("price_paise"), false);
		audit.record(expert, "SHOP_ORDER", "shop_item", itemId, null);
		return shop(expert);
	}

	public List<Map<String, Object>> courses(UUID expert) {
		experts.require(expert, false);
		return db.json("SELECT c.id, c.title, c.minutes, c.lessons, coalesce(p.lessons_done, 0) AS \"lessonsDone\" "
				+ "FROM courses c LEFT JOIN course_progress p ON p.course_id = c.id AND p.expert_id = ? "
				+ "ORDER BY c.display_order", expert);
	}

	public List<Map<String, Object>> finishLesson(UUID expert, String courseId) {
		experts.require(expert, true);
		db.require("Course", "SELECT id FROM courses WHERE id = ?", courseId);
		db.update("INSERT INTO course_progress (expert_id, course_id, lessons_done) VALUES (?, ?, 1) "
				+ "ON CONFLICT (expert_id, course_id) DO UPDATE SET lessons_done = least(course_progress.lessons_done + 1, "
				+ "(SELECT cardinality(lessons) FROM courses WHERE id = excluded.course_id))", expert, courseId);
		return courses(expert);
	}

	// ---------------------------------------------------------------- referrals, benefits, updates

	public List<Map<String, Object>> referrals(UUID expert) {
		experts.require(expert, false);
		return db.json("SELECT name, substr(phone_e164, 4) AS \"phone\", status, created_at AS \"createdAt\" "
				+ "FROM expert_referrals WHERE expert_id = ? ORDER BY created_at DESC", expert);
	}

	public List<Map<String, Object>> refer(UUID expert, ExpertRequests.Referral req) {
		Db.Row me = experts.require(expert, true);
		limiter.hit("refer", expert.toString(), 20, Duration.ofDays(1));
		String phone = PhoneNumbers.toE164(req.phone());
		if (phone.equals(me.str("phone_e164"))) {
			throw invalid("phone", "You cannot refer your own number");
		}
		if (db.update("INSERT INTO expert_referrals (expert_id, name, phone_e164) VALUES (?, ?, ?) ON CONFLICT DO NOTHING",
				expert, req.name().trim(), phone) == 0) {
			throw new ApiException(ErrorCode.CONFLICT, "You already invited this number");
		}
		// Sent after this transaction commits (NotificationService.deliver).
		db.update("INSERT INTO sms_outbox (created_by, phone_enc, message) VALUES (?, ?, ?)", expert,
				crypto.encryptText(phone), "You are invited to join HerCare as an expert.");
		return referrals(expert);
	}

	public Map<String, Object> insurance(UUID expert) {
		experts.require(expert, false);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("policies", db.json("SELECT kind, policy_no AS \"policyNo\", plan_name AS \"plan\", "
				+ "cover_paise AS \"coverPaise\", valid_till AS \"validTill\" FROM insurance_policies WHERE expert_id = ? "
				+ "ORDER BY kind", expert));
		out.put("nominee", db.find("SELECT name, name_enc, relation FROM nominees WHERE expert_id = ?", expert)
				.map(r -> Map.<String, Object>of("name", crypto.reveal(r.str("name_enc"), r.str("name")),
						"relation", r.str("relation")))
				.orElse(null));
		return out;
	}

	public Map<String, Object> saveNominee(UUID expert, ExpertRequests.Nominee req) {
		experts.require(expert, true);
		db.update("INSERT INTO nominees (expert_id, name_enc, relation) VALUES (?, ?, ?) ON CONFLICT (expert_id) "
				+ "DO UPDATE SET name = NULL, name_enc = excluded.name_enc, relation = excluded.relation, "
				+ "updated_at = now()", expert, crypto.encryptText(req.name().trim()), req.relation());
		return insurance(expert);
	}

	public List<Map<String, Object>> hospitals(UUID expert, String query) {
		Db.Row e = experts.require(expert, false);
		String q = "%" + (query == null ? "" : query.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_"))
				+ "%";
		return db.rows("SELECT name, area, latitude, longitude FROM hospitals WHERE active "
				+ "AND (name ILIKE ? OR area ILIKE ?) ORDER BY name LIMIT 100", q, q).stream().map(r -> {
					Map<String, Object> h = new LinkedHashMap<>();
					h.put("name", r.str("name"));
					h.put("area", r.str("area"));
					h.put("distanceKm", JobService.distanceKm(e.dbl("latitude"), e.dbl("longitude"), r.dbl("latitude"),
							r.dbl("longitude")));
					return h;
				}).toList();
	}

	public Map<String, Object> updates(UUID expert) {
		experts.require(expert, false);
		LocalDate today = schedule.today();
		List<Map<String, Object>> updates = db.rows("SELECT kind, title, body, published_at FROM announcements "
				+ "WHERE active AND published_at <= now() ORDER BY published_at DESC LIMIT 50").stream().map(r -> {
					Map<String, Object> u = new LinkedHashMap<>();
					u.put("kind", r.str("kind"));
					u.put("title", r.str("title"));
					u.put("body", r.str("body"));
					u.put("daysAgo", ChronoUnit.DAYS.between(
							LocalDate.ofInstant(r.time("published_at"), schedule.zone()), today));
					return u;
				}).toList();
		return Map.of("updates", updates, "stories",
				db.json("SELECT scene, title, body FROM stories ORDER BY display_order"));
	}

	private static ApiException invalid(String field, String message) {
		return new ApiException(ErrorCode.VALIDATION_FAILED, "Validation failed", Map.of(field, message));
	}
}
