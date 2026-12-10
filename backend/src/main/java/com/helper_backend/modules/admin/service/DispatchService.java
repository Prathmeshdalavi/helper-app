package com.helper_backend.modules.admin.service;

import java.time.Clock;
import java.time.Duration;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.common.audit.Audit;
import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.common.provider.Providers;
import com.helper_backend.modules.booking.service.BookingLog;
import com.helper_backend.modules.helper.domain.ExpertLevel;
import com.helper_backend.modules.helper.service.ExpertService;
import com.helper_backend.modules.configuration.ConfigSnapshot;
import com.helper_backend.modules.configuration.ConfigurationService;
import com.helper_backend.modules.configuration.SettingCatalog;
import com.helper_backend.modules.notification.NotificationService;
import com.helper_backend.modules.pricing.PricingService;
import com.helper_backend.modules.onboarding.OnboardingService;

/** Ranks experts for a visit and lets operations assign one by hand. */
@Service
@Transactional
public class DispatchService {

	private final Db db;
	private final Audit audit;
	private final BookingLog bookingLog;
	private final ExpertService experts;
	private final Providers.Maps maps;
	private final PricingService pricing;
	private final ConfigurationService configuration;
	private final SettingCatalog settings;
	private final Clock clock;
	private final OnboardingService onboarding;
	private final NotificationService notifications;

	public DispatchService(Db db, Audit audit, BookingLog bookingLog, ExpertService experts, Providers.Maps maps,
			PricingService pricing, Clock clock, OnboardingService onboarding, ConfigurationService configuration,
			SettingCatalog settings, NotificationService notifications) {
		this.notifications = notifications;
		this.configuration = configuration;
		this.settings = settings;
		this.onboarding = onboarding;
		this.db = db;
		this.audit = audit;
		this.bookingLog = bookingLog;
		this.experts = experts;
		this.maps = maps;
		this.pricing = pricing;
		this.clock = clock;
	}

	/**
	 * Approved weights: ETA 40, distance 25, rating 15, experience 10, fairness 10. Each input is
	 * scaled to 0..1 (30 minutes, 5 km, 5 stars, 100 visits, 20 visits in a week). Unknown location
	 * scores zero for ETA and distance; an unrated expert counts as four stars.
	 */
	static double score(Integer etaMinutes, Double distanceKm, Double rating, long completed, long lastWeek) {
		return score(new SettingCatalog.Weights(40, 25, 15, 10, 10), etaMinutes, distanceKm, rating, completed, lastWeek);
	}

	static double score(SettingCatalog.Weights w, Integer etaMinutes, Double distanceKm, Double rating, long completed,
			long lastWeek) {
		double eta = etaMinutes == null ? 0 : 1 - Math.min(etaMinutes, 30) / 30.0;
		double distance = distanceKm == null ? 0 : 1 - Math.min(distanceKm, 5) / 5.0;
		double stars = (rating == null ? 4 : rating) / 5.0;
		double experience = Math.min(completed, 100) / 100.0;
		double fairness = 1 - Math.min(lastWeek, 20) / 20.0;
		return (w.eta() * eta + w.distance() * distance + w.rating() * stars + w.experience() * experience
				+ w.fairness() * fairness) / 100.0;
	}

	/** Online, active experts without a live visit, best first. */
	@Transactional(readOnly = true)
	public List<Map<String, Object>> candidates(UUID bookingId) {
		Db.Row b = db.require("Booking", "SELECT * FROM bookings WHERE id = ?", bookingId);
		var rows = db.rows("""
				SELECT e.user_id, e.code, u.full_name, e.latitude, e.longitude, e.location_at,
				       (SELECT avg(r.stars)::float8 FROM booking_ratings r JOIN bookings x ON x.id = r.booking_id
				         WHERE x.expert_id = e.user_id) AS rating,
				       (SELECT count(*) FROM bookings x WHERE x.expert_id = e.user_id AND x.status = 'COMPLETED') AS done,
				       (SELECT count(*) FROM bookings x WHERE x.expert_id = e.user_id AND x.status = 'COMPLETED'
				           AND x.completed_at > ?) AS recent
				  FROM experts e JOIN users u ON u.id = e.user_id AND u.status = 'ACTIVE'
				 WHERE e.online AND e.status = 'ACTIVE' AND e.user_id <> ?
				   AND NOT EXISTS (SELECT 1 FROM bookings x WHERE x.expert_id = e.user_id
				                    AND x.status IN ('ASSIGNED', 'ARRIVED', 'IN_PROGRESS'))
				   AND NOT EXISTS (SELECT 1 FROM user_blocks k
				                    WHERE (k.blocker_id = ? AND k.blocked_id = e.user_id)
				                       OR (k.blocker_id = e.user_id AND k.blocked_id = ?))
				   AND NOT EXISTS (SELECT 1 FROM booking_incidents i WHERE i.booking_id = ? AND i.expert_id = e.user_id
				                    AND i.kind = 'WORKER_NO_SHOW')
				 LIMIT 500
				""", clock.instant().minus(Duration.ofDays(7)), b.uuid("customer_id"), b.uuid("customer_id"),
				b.uuid("customer_id"), bookingId);
		ConfigSnapshot config = configuration.current();
		SettingCatalog.Weights weights = config.get(settings.weights);
		boolean sensitive = config.get(settings.highRiskServices).contains(b.str("service_title"));
		return rows.stream().filter(e -> !sensitive || onboarding.clearedForHighRisk(e.uuid("user_id"))).map(e -> {
			Providers.Route route = b.dbl("latitude") == null || e.dbl("latitude") == null ? null
					: maps.route(e.dbl("latitude"), e.dbl("longitude"), b.dbl("latitude"), b.dbl("longitude"));
			Map<String, Object> out = new LinkedHashMap<>();
			out.put("expertId", e.uuid("user_id"));
			out.put("code", e.str("code"));
			out.put("name", e.str("full_name"));
			out.put("distanceKm", route == null ? null : Math.round(route.distanceKm() * 10) / 10.0);
			out.put("etaMinutes", route == null ? null : route.etaMinutes());
			out.put("etaSimulated", route != null && route.simulated());
			out.put("score", Math.round(score(weights, route == null ? null : route.etaMinutes(),
					route == null ? null : route.distanceKm(), e.dbl("rating"), e.lng("done"), e.lng("recent")) * 1000)
					/ 1000.0);
			return out;
		}).sorted(Comparator.comparingDouble((Map<String, Object> m) -> (double) m.get("score")).reversed()).toList();
	}

	/**
	 * Takes a visit that has not started away from its expert and gives it to another, or back to the
	 * queue when no expert is named. The price and the booking's terms do not change.
	 */
	public void reassign(UUID admin, UUID bookingId, UUID expert, String reason) {
		Db.Row b = db.require("Booking", "SELECT * FROM bookings WHERE id = ? FOR UPDATE", bookingId);
		UUID previous = b.uuid("expert_id");
		if (!"ASSIGNED".equals(b.str("status")) && !"ARRIVED".equals(b.str("status"))) {
			throw new ApiException(ErrorCode.INVALID_STATE,
					"Only an assigned visit that has not started can be reassigned");
		}
		if (expert != null && candidates(bookingId).stream().noneMatch(c -> expert.equals(c.get("expertId")))) {
			throw new ApiException(ErrorCode.INVALID_STATE, "That expert is not available");
		}
		// The offer row keeps dispatch from sending this visit to the same expert again.
		db.update("INSERT INTO job_offers (booking_id, expert_id, status, pay_paise, expires_at) "
				+ "VALUES (?, ?, 'WITHDRAWN', 0, now()) "
				+ "ON CONFLICT (booking_id, expert_id) DO UPDATE SET status = 'WITHDRAWN'", bookingId, previous);
		Integer pay = null;
		if (expert != null) {
			experts.require(expert, true);
			db.update("UPDATE job_offers SET status = 'WITHDRAWN' WHERE (booking_id = ? OR expert_id = ?) "
					+ "AND status = 'PENDING'", bookingId, expert);
			pay = pricing.workerPay(b, expert, experts.level(expert), false);
		}
		String status = expert == null ? "CONFIRMED" : "ASSIGNED";
		// A new start code, so the expert taken off the visit cannot start it.
		db.update("UPDATE bookings SET status = ?, expert_id = ?, expert_pay_paise = ?, "
				+ "assigned_at = CASE WHEN ?::boolean THEN now() END, arrived_at = NULL, before_photo_id = NULL, "
				+ "preferred_expert_id = NULL, check_in_code = ?, updated_at = now() WHERE id = ?", status, expert, pay,
				expert != null, String.format("%04d", ThreadLocalRandom.current().nextInt(10_000)), bookingId);
		bookingLog.status(bookingId, status, admin);
		notifications.event(previous, "JOB_REMOVED", b.str("service_title"), bookingId, String.valueOf(clock.millis()));
		audit.record(admin, "JOB_REASSIGNED", "booking", bookingId,
				previous + " -> " + (expert == null ? "queue" : expert) + ": " + reason);
	}

	public void assign(UUID admin, UUID bookingId, UUID expert) {
		Db.Row b = db.require("Booking", "SELECT * FROM bookings WHERE id = ? FOR UPDATE", bookingId);
		if (!"CONFIRMED".equals(b.str("status"))) {
			throw new ApiException(ErrorCode.INVALID_STATE, "Only a paid, unassigned visit can be assigned");
		}
		if (candidates(bookingId).stream().noneMatch(c -> expert.equals(c.get("expertId")))) {
			throw new ApiException(ErrorCode.INVALID_STATE, "That expert is not available");
		}
		experts.require(expert, true);
		ExpertLevel level = experts.level(expert);
		db.update("UPDATE job_offers SET status = 'WITHDRAWN' WHERE (booking_id = ? OR expert_id = ?) "
				+ "AND status = 'PENDING'", bookingId, expert);
		db.update("UPDATE bookings SET status = 'ASSIGNED', expert_id = ?, expert_pay_paise = ?, assigned_at = now(), "
				+ "updated_at = now() WHERE id = ?", expert, pricing.workerPay(b, expert, level, false), bookingId);
		bookingLog.status(bookingId, "ASSIGNED", admin);
		audit.record(admin, "JOB_ASSIGNED_BY_HAND", "booking", bookingId, expert.toString());
	}
}
