package com.helper_backend.modules.helper.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.helper_backend.common.audit.Audit;
import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.common.storage.FileStore;
import com.helper_backend.common.util.Money;
import com.helper_backend.modules.ledger.LedgerService;
import com.helper_backend.modules.onboarding.OnboardingService;
import com.helper_backend.config.Geo;
import com.helper_backend.config.VisitProperties;
import com.helper_backend.modules.auth.service.RateLimiter;
import com.helper_backend.modules.booking.service.BookingLog;
import com.helper_backend.modules.booking.service.ScheduleRules;
import com.helper_backend.modules.configuration.ConfigSnapshot;
import com.helper_backend.modules.configuration.ConfigurationService;
import com.helper_backend.modules.configuration.SettingCatalog;
import com.helper_backend.modules.pricing.PricingService;

/**
 * Dispatch and the live job. The app polls for an offer and the server hands out the oldest due
 * visit to every eligible expert who asks. The first to accept wins: accept locks the booking and
 * withdraws the other offers; unique indexes keep one pending offer and one live job per expert.
 */
@Service
@Transactional
public class JobService {

	/** How long a customer's chosen helper gets the visit before it opens to everyone. */
	/** Older positions are ignored; the apps do not send location yet. */
	private static final Duration LOCATION_FRESH = Duration.ofSeconds(60);
	private static final int STREAK_DAYS = 6;
	private static final int STREAK_COINS = 5;
	private static final int PERFECT_JOB_COINS = 3;

	private final Db db;
	private final ExpertService experts;
	private final FileStore files;
	private final BookingLog bookingLog;
	private final ScheduleRules schedule;
	private final RateLimiter limiter;
	private final Audit audit;
	private final ConfigurationService configuration;
	private final SettingCatalog settings;
	private final PricingService pricing;
	private final Clock clock;

	private final LedgerService ledger;
	private final OnboardingService onboarding;
	private final VisitProperties visit;

	public JobService(Db db, ExpertService experts, FileStore files, BookingLog bookingLog, ScheduleRules schedule,
			RateLimiter limiter, Audit audit, Clock clock, LedgerService ledger, OnboardingService onboarding,
			VisitProperties visit, ConfigurationService configuration, SettingCatalog settings, PricingService pricing) {
		this.configuration = configuration;
		this.settings = settings;
		this.pricing = pricing;
		this.onboarding = onboarding;
		this.visit = visit;
		this.ledger = ledger;
		this.db = db;
		this.experts = experts;
		this.files = files;
		this.bookingLog = bookingLog;
		this.schedule = schedule;
		this.limiter = limiter;
		this.audit = audit;
		this.clock = clock;
	}

	/** @return the waiting offer, a new one if a visit is due, or null. */
	public Map<String, Object> currentOffer(UUID expert) {
		Db.Row e = experts.require(expert, true);
		Instant now = clock.instant();
		db.update("UPDATE job_offers SET status = 'EXPIRED' WHERE status = 'PENDING' AND expires_at <= ?", now);
		var pending = db.find("SELECT * FROM job_offers WHERE expert_id = ? AND status = 'PENDING'", expert);
		if (pending.isPresent()) {
			return offerView(pending.get());
		}
		if (!e.bool("online") || liveJob(expert) != null) {
			return null;
		}
		ConfigSnapshot config = configuration.current();
		int dailyLimit = config.get(settings.maxDailyMinutes);
		long workedToday = dailyLimit == 0 ? 0 : db.count("SELECT coalesce(sum(minutes + extra_minutes), 0) FROM bookings "
				+ "WHERE expert_id = ? AND status = 'COMPLETED' AND completed_at >= ?", expert,
				schedule.today().atStartOfDay(schedule.zone()).toInstant());
		var due = db.find("""
				SELECT b.* FROM bookings b
				 WHERE b.status = 'CONFIRMED' AND b.start_at <= ? AND b.customer_id <> ?
				   AND (?::boolean OR NOT (b.service_title = ANY(string_to_array(?, ','))))
				   AND (?::int = 0 OR ?::bigint + b.minutes <= ?::int)
				   AND (b.preferred_expert_id IS NULL OR b.preferred_expert_id = ? OR b.updated_at <= ?)
				   AND NOT EXISTS (SELECT 1 FROM job_offers o WHERE o.booking_id = b.id AND o.expert_id = ?)
				   AND NOT EXISTS (SELECT 1 FROM user_blocks x
				                    WHERE (x.blocker_id = b.customer_id AND x.blocked_id = ?)
				                       OR (x.blocker_id = ? AND x.blocked_id = b.customer_id))
				   AND (b.latitude IS NULL OR NOT EXISTS (
				        SELECT 1 FROM experts me WHERE me.user_id = ? AND me.location_at > ?
				           AND 12742 * asin(least(1, sqrt(
				                 power(sin(radians(b.latitude - me.latitude) / 2), 2) + cos(radians(me.latitude))
				                 * cos(radians(b.latitude)) * power(sin(radians(b.longitude - me.longitude) / 2), 2))))
				               > CASE WHEN b.updated_at > ? THEN ?::int ELSE ?::int END))
				   AND (b.latitude IS NULL OR b.longitude IS NULL
				        OR NOT EXISTS (SELECT 1 FROM expert_zones z WHERE z.expert_id = ?)
				        OR EXISTS (SELECT 1 FROM expert_zones z JOIN service_zones s ON s.id = z.zone_id AND s.active
				                    WHERE z.expert_id = ? AND CASE WHEN s.boundary_geojson IS NOT NULL
				                          THEN zone_outline_covers(s.boundary_geojson, b.latitude, b.longitude)
				                          ELSE 12742 * asin(least(1, sqrt(
				                          power(sin(radians(b.latitude - s.latitude) / 2), 2) + cos(radians(s.latitude))
				                          * cos(radians(b.latitude)) * power(sin(radians(b.longitude - s.longitude) / 2), 2))))
				                          <= s.radius_km END))
				 ORDER BY (b.preferred_expert_id = ?) DESC NULLS LAST, b.start_at
				 LIMIT 1 FOR SHARE OF b SKIP LOCKED
				""", now.plusSeconds(60L * config.get(settings.dispatchLeadMinutes)), expert,
				onboarding.clearedForHighRisk(expert), String.join(",", config.get(settings.highRiskServices)),
				dailyLimit, workedToday, dailyLimit, expert,
				now.minusSeconds(config.get(settings.preferredHeadStartSeconds)), expert, expert, expert, expert,
				now.minusSeconds(config.get(settings.locationFreshSeconds)),
				now.minusSeconds(config.get(settings.expandAfterSeconds)), config.get(settings.initialRadiusKm),
				config.get(settings.expandedRadiusKm), expert, expert, expert);
		if (due.isEmpty()) {
			return null;
		}
		Db.Row b = due.get();
		UUID offerId = UUID.randomUUID();
		db.update("INSERT INTO job_offers (id, booking_id, expert_id, status, pay_paise, expires_at) "
				+ "VALUES (?, ?, ?, 'PENDING', ?, ?)", offerId, b.uuid("id"), expert,
				pricing.workerPay(b, expert, experts.level(expert), false), now.plusSeconds(config.get(settings.offerTtlSeconds)));
		return offerView(db.require("Offer", "SELECT * FROM job_offers WHERE id = ?", offerId));
	}

	public Map<String, Object> accept(UUID expert, UUID offerId) {
		experts.require(expert, true);
		Db.Row ref = db.require("Offer", "SELECT booking_id FROM job_offers WHERE id = ? AND expert_id = ?", offerId,
				expert);
		Db.Row b = db.require("Booking", "SELECT * FROM bookings WHERE id = ? FOR UPDATE", ref.uuid("booking_id"));
		Db.Row offer = db.require("Offer", "SELECT * FROM job_offers WHERE id = ? FOR UPDATE", offerId);
		if (!"PENDING".equals(offer.str("status")) || !offer.time("expires_at").isAfter(clock.instant())
				|| !"CONFIRMED".equals(b.str("status"))) {
			throw new ApiException(ErrorCode.INVALID_STATE, "This request is no longer available");
		}
		if (liveJob(expert) != null) {
			throw new ApiException(ErrorCode.INVALID_STATE, "Finish your current job first");
		}
		db.update("UPDATE job_offers SET status = 'ACCEPTED' WHERE id = ?", offerId);
		db.update("UPDATE job_offers SET status = 'WITHDRAWN' WHERE booking_id = ? AND status = 'PENDING'", b.uuid("id"));
		db.update("UPDATE bookings SET status = 'ASSIGNED', expert_id = ?, expert_pay_paise = ?, assigned_at = now(), "
				+ "updated_at = now() WHERE id = ?", expert, offer.num("pay_paise"), b.uuid("id"));
		bookingLog.status(b.uuid("id"), "ASSIGNED", expert);
		return jobView(db.require("Job", "SELECT * FROM bookings WHERE id = ?", b.uuid("id")), expert);
	}

	public void decline(UUID expert, UUID offerId) {
		experts.require(expert, true);
		db.require("Offer", "SELECT id FROM job_offers WHERE id = ? AND expert_id = ?", offerId, expert);
		db.update("UPDATE job_offers SET status = 'DECLINED' WHERE id = ? AND status = 'PENDING'", offerId);
	}

	public Map<String, Object> activeJob(UUID expert) {
		experts.require(expert, false);
		Db.Row job = liveJob(expert);
		return job == null ? null : jobView(job, expert);
	}

	public Map<String, Object> job(UUID expert, UUID bookingId) {
		experts.require(expert, false);
		return jobView(db.require("Job", "SELECT * FROM bookings WHERE id = ? AND expert_id = ?", bookingId, expert),
				expert);
	}

	public Map<String, Object> arrive(UUID expert, UUID id) {
		requireAtTheDoor(expert, lockJob(expert, id, "ASSIGNED"));
		db.update("UPDATE bookings SET status = 'ARRIVED', arrived_at = now(), updated_at = now() WHERE id = ?", id);
		bookingLog.status(id, "ARRIVED", expert);
		return job(expert, id);
	}

	/** Checked only when a fresh position is known: the worker app does not send location yet. */
	private void requireAtTheDoor(UUID expert, Db.Row booking) {
		if (booking.dbl("latitude") == null) {
			return;
		}
		db.find("SELECT latitude, longitude FROM experts WHERE user_id = ? AND location_at > ?", expert,
				clock.instant().minus(LOCATION_FRESH)).ifPresent(e -> {
			if (Geo.distanceKm(e.dbl("latitude"), e.dbl("longitude"), booking.dbl("latitude"),
					booking.dbl("longitude")) * 1000 > visit.arrivalRadiusMeters()) {
				throw new ApiException(ErrorCode.INVALID_STATE, "You are not at the address yet");
			}
		});
	}

	public Map<String, Object> photo(UUID expert, UUID id, boolean before, MultipartFile file) {
		lockJob(expert, id, before ? "ARRIVED" : "IN_PROGRESS");
		limiter.hit("photo", expert.toString(), 60, Duration.ofHours(1));
		UUID fileId = files.save(expert, before ? "JOB_BEFORE" : "JOB_AFTER", file);
		db.update("UPDATE bookings SET " + (before ? "before_photo_id" : "after_photo_id")
				+ " = ?, updated_at = now() WHERE id = ?", fileId, id);
		return job(expert, id);
	}

	/** The customer reads the 4 digit code out at the door. Guessing is rate limited. */
	public Map<String, Object> start(UUID expert, UUID id, String code) {
		limiter.hit("jobcode", id.toString(), 5, Duration.ofMinutes(15));
		Db.Row b = lockJob(expert, id, "ARRIVED");
		if (b.uuid("before_photo_id") == null) {
			throw new ApiException(ErrorCode.INVALID_STATE, "Take the before photo first");
		}
		if (!b.str("check_in_code").equals(code)) {
			throw new ApiException(ErrorCode.CODE_INVALID, "That code does not match");
		}
		db.update("UPDATE bookings SET status = 'IN_PROGRESS', started_at = now(), updated_at = now() WHERE id = ?", id);
		bookingLog.status(id, "IN_PROGRESS", expert);
		return job(expert, id);
	}

	public Map<String, Object> tasks(UUID expert, UUID id, List<String> done) {
		Db.Row b = lockJob(expert, id, "IN_PROGRESS");
		List<String> allowed = JobTasks.forService(b.str("service_title"));
		if (!allowed.containsAll(done)) {
			throw new ApiException(ErrorCode.VALIDATION_FAILED, "Validation failed",
					Map.of("doneTasks", "Unknown task for this job"));
		}
		db.update("UPDATE bookings SET done_tasks = string_to_array(?, ','), updated_at = now() WHERE id = ?",
				String.join(",", done.stream().distinct().toList()), id);
		return job(expert, id);
	}

	/** Needs every task and the after photo, as the app does. The check-out code is verified if sent. */
	public Map<String, Object> complete(UUID expert, UUID id, String checkOutCode) {
		Db.Row b = lockJob(expert, id, "IN_PROGRESS");
		if (b.uuid("after_photo_id") == null
				|| !b.list("done_tasks").containsAll(JobTasks.forService(b.str("service_title")))) {
			throw new ApiException(ErrorCode.INVALID_STATE, "Finish every task and take the after photo first");
		}
		if (checkOutCode == null && pricing.terms(b).policy().completionCodeRequired()) {
			throw new ApiException(ErrorCode.CODE_INVALID, "Ask the customer for the completion code");
		}
		if (checkOutCode != null && !b.str("check_out_code").equals(checkOutCode)) {
			limiter.hit("outcode", id.toString(), 5, Duration.ofMinutes(15));
			throw new ApiException(ErrorCode.CODE_INVALID, "That code does not match");
		}
		LocalDate today = schedule.today();
		// Paid extra time is paid to the expert at the same rate.
		int pay = b.num("expert_pay_paise");
		if (b.num("extra_minutes") > 0) {
			pay += pricing.workerPay(b, expert, experts.level(expert), true);
		}
		db.update("UPDATE bookings SET status = 'COMPLETED', completed_at = now(), expert_pay_paise = ?, "
				+ "updated_at = now() WHERE id = ?", pay, id);
		db.update("INSERT INTO earning_entries (expert_id, type, amount_paise, booking_id, occurred_on) "
				+ "VALUES (?, 'JOB', ?, ?, ?) ON CONFLICT DO NOTHING", expert, pay, id, today);
		awardStreak(expert, today);
		ledger.visitCompleted(id, b.uuid("customer_id"), expert, (long) b.num("total_paise") + b.num("extra_paise"),
				b.num("tax_paise"), pay);
		bookingLog.status(id, "COMPLETED", expert);
		audit.record(expert, "JOB_COMPLETED", "booking", id, "pay=" + pay);
		return job(expert, id);
	}

	/** The expert's answer to a request for extra time. */
	public Map<String, Object> answerExtension(UUID expert, UUID id, boolean approve) {
		lockJob(expert, id, "IN_PROGRESS");
		if (db.update("UPDATE extension_requests SET status = ?, decided_at = now() WHERE booking_id = ? "
				+ "AND status = 'PENDING'", approve ? "APPROVED" : "DECLINED", id) == 0) {
			throw new ApiException(ErrorCode.INVALID_STATE, "There is no request waiting for an answer");
		}
		audit.record(expert, approve ? "EXTENSION_APPROVED" : "EXTENSION_DECLINED", "booking", id, null);
		return job(expert, id);
	}

	public void rateCustomer(UUID expert, UUID id, int stars) {
		lockJob(expert, id, "COMPLETED");
		if (db.update("INSERT INTO customer_ratings (booking_id, stars) VALUES (?, ?) ON CONFLICT DO NOTHING", id,
				stars) == 0) {
			throw new ApiException(ErrorCode.CONFLICT, "This visit is already rated");
		}
	}

	public Map<String, Object> today(UUID expert) {
		experts.require(expert, false);
		LocalDate today = schedule.today();
		Instant from = today.atStartOfDay(schedule.zone()).toInstant();
		Db.Row r = db.require("Summary", "SELECT count(*) AS jobs, coalesce(sum(expert_pay_paise), 0) AS earned, "
				+ "coalesce(sum(minutes + extra_minutes), 0) AS minutes FROM bookings "
				+ "WHERE expert_id = ? AND status = 'COMPLETED' AND completed_at >= ?", expert, from);
		return Map.of("jobsToday", r.num("jobs"), "earnedToday", Money.rupees(r.lng("earned")),
				"minutesToday", r.num("minutes"));
	}

	public List<Map<String, Object>> history(UUID expert) {
		experts.require(expert, false);
		return db.rows("SELECT * FROM bookings WHERE expert_id = ? AND status = 'COMPLETED' "
				+ "ORDER BY completed_at DESC LIMIT 100", expert).stream().map(b -> jobView(b, expert)).toList();
	}

	private void awardStreak(UUID expert, LocalDate today) {
		long days = db.count("SELECT count(DISTINCT occurred_on) FROM earning_entries WHERE expert_id = ? "
				+ "AND type = 'JOB' AND occurred_on > ? AND occurred_on <= ?", expert, today.minusDays(STREAK_DAYS), today);
		long recent = db.count("SELECT count(*) FROM coin_entries WHERE expert_id = ? AND source = 'streak' "
				+ "AND earned_on > ?", expert, today.minusDays(STREAK_DAYS));
		if (days == STREAK_DAYS && recent == 0) {
			db.update("INSERT INTO coin_entries (expert_id, source, coins, earned_on) VALUES (?, 'streak', ?, ?) "
					+ "ON CONFLICT DO NOTHING", expert, STREAK_COINS, today);
		}
	}

	private Db.Row liveJob(UUID expert) {
		return db.find("SELECT * FROM bookings WHERE expert_id = ? AND status IN ('ASSIGNED', 'ARRIVED', 'IN_PROGRESS')",
				expert).orElse(null);
	}

	private Db.Row lockJob(UUID expert, UUID id, String expected) {
		experts.require(expert, false);
		Db.Row b = db.require("Job", "SELECT * FROM bookings WHERE id = ? AND expert_id = ? FOR UPDATE", id, expert);
		if (!expected.equals(b.str("status"))) {
			throw new ApiException(ErrorCode.INVALID_STATE, "The job is not at that step");
		}
		return b;
	}

	private Map<String, Object> offerView(Db.Row offer) {
		Db.Row b = db.require("Booking", "SELECT * FROM bookings WHERE id = ?", offer.uuid("booking_id"));
		Map<String, Object> job = base(b, offer.uuid("expert_id"), offer.num("pay_paise"));
		// Name and exact address stay private until the job is accepted.
		job.put("customer", "");
		job.put("address", null);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("offerId", offer.uuid("id"));
		out.put("expiresAt", offer.time("expires_at"));
		out.put("answerWithinSeconds", Math.max(0, Duration.between(clock.instant(), offer.time("expires_at")).toSeconds()));
		out.put("job", job);
		return out;
	}

	private Map<String, Object> jobView(Db.Row b, UUID expert) {
		Map<String, Object> job = base(b, expert, b.num("expert_pay_paise"));
		String status = b.str("status");
		boolean live = List.of("ASSIGNED", "ARRIVED", "IN_PROGRESS").contains(status);
		String customer = db.require("Customer", "SELECT full_name FROM users WHERE id = ?", b.uuid("customer_id"))
				.str("full_name");
		job.put("customer", customer);
		job.put("address", live ? b.str("address_line1") + ", " + b.str("address_line2") : null);
		job.put("latitude", live ? b.dbl("latitude") : null);
		job.put("longitude", live ? b.dbl("longitude") : null);
		job.put("stage", switch (status) {
			case "ASSIGNED" -> "onTheWay";
			case "ARRIVED" -> "arrived";
			case "IN_PROGRESS" -> "working";
			case "COMPLETED" -> "completed";
			default -> "cancelled";
		});
		job.put("doneTasks", b.list("done_tasks"));
		job.put("beforePhoto", b.uuid("before_photo_id") != null);
		job.put("afterPhoto", b.uuid("after_photo_id") != null);
		job.put("startedAt", b.time("started_at"));
		job.put("completedAt", b.time("completed_at"));
		job.put("extraMinutes", b.num("extra_minutes"));
		job.put("completionCodeRequired", pricing.terms(b).policy().completionCodeRequired());
		job.put("extensionRequest", !"IN_PROGRESS".equals(status) ? null
				: db.find("SELECT status, minutes FROM extension_requests WHERE booking_id = ? "
						+ "ORDER BY created_at DESC LIMIT 1", b.uuid("id"))
						.map(r -> Map.of("status", r.str("status"), "minutes", r.num("minutes"))).orElse(null));
		return job;
	}

	private Map<String, Object> base(Db.Row b, UUID expert, int payPaise) {
		Db.Row e = db.require("Expert", "SELECT latitude, longitude FROM experts WHERE user_id = ?", expert);
		Double distance = distanceKm(e.dbl("latitude"), e.dbl("longitude"), b.dbl("latitude"), b.dbl("longitude"));
		Map<String, Object> job = new LinkedHashMap<>();
		job.put("id", b.uuid("id"));
		job.put("code", b.str("code"));
		job.put("service", b.str("service_title"));
		job.put("area", area(b.str("address_line2")));
		job.put("distanceKm", distance);
		job.put("etaMinutes", distance == null ? configuration.current().get(settings.defaultEtaMinutes) : (int) Math.max(3, Math.round(distance * 6)));
		job.put("startAt", b.time("start_at"));
		job.put("durationMinutes", b.num("minutes") + b.num("extra_minutes"));
		job.put("pay", Money.rupees(payPaise));
		job.put("coins", PERFECT_JOB_COINS);
		job.put("tasks", new ArrayList<>(JobTasks.forService(b.str("service_title"))));
		job.put("note", "");
		return job;
	}

	/** The last two comma separated parts: neighbourhood level, never the flat or building. */
	static String area(String line2) {
		String[] parts = line2.split(",");
		int from = Math.max(0, parts.length - 2);
		return String.join(",", java.util.Arrays.copyOfRange(parts, from, parts.length)).trim();
	}

	static Double distanceKm(Double lat1, Double lng1, Double lat2, Double lng2) {
		if (lat1 == null || lng1 == null || lat2 == null || lng2 == null) {
			return null;
		}
		double dLat = Math.toRadians(lat2 - lat1);
		double dLng = Math.toRadians(lng2 - lng1);
		double a = Math.pow(Math.sin(dLat / 2), 2) + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
				* Math.pow(Math.sin(dLng / 2), 2);
		return Math.round(2 * 6371 * Math.asin(Math.sqrt(a)) * 10) / 10.0;
	}
}
