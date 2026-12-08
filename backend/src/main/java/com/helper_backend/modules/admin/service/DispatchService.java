package com.helper_backend.modules.admin.service;

import java.time.Clock;
import java.time.Duration;
import java.util.Comparator;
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
import com.helper_backend.common.provider.Providers;
import com.helper_backend.modules.booking.service.BookingLog;
import com.helper_backend.modules.helper.domain.ExpertLevel;
import com.helper_backend.modules.helper.service.ExpertService;
import com.helper_backend.modules.helper.service.ScheduleDay;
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
	private final ScheduleDay days;
	private final Clock clock;
	private final OnboardingService onboarding;

	public DispatchService(Db db, Audit audit, BookingLog bookingLog, ExpertService experts, Providers.Maps maps,
			ScheduleDay days, Clock clock, OnboardingService onboarding) {
		this.onboarding = onboarding;
		this.db = db;
		this.audit = audit;
		this.bookingLog = bookingLog;
		this.experts = experts;
		this.maps = maps;
		this.days = days;
		this.clock = clock;
	}

	/**
	 * Approved weights: ETA 40, distance 25, rating 15, experience 10, fairness 10. Each input is
	 * scaled to 0..1 (30 minutes, 5 km, 5 stars, 100 visits, 20 visits in a week). Unknown location
	 * scores zero for ETA and distance; an unrated expert counts as four stars.
	 */
	static double score(Integer etaMinutes, Double distanceKm, Double rating, long completed, long lastWeek) {
		double eta = etaMinutes == null ? 0 : 1 - Math.min(etaMinutes, 30) / 30.0;
		double distance = distanceKm == null ? 0 : 1 - Math.min(distanceKm, 5) / 5.0;
		double stars = (rating == null ? 4 : rating) / 5.0;
		double experience = Math.min(completed, 100) / 100.0;
		double fairness = 1 - Math.min(lastWeek, 20) / 20.0;
		return 0.40 * eta + 0.25 * distance + 0.15 * stars + 0.10 * experience + 0.10 * fairness;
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
		boolean sensitive = OnboardingService.HIGH_RISK.contains(b.str("service_title"));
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
			out.put("score", Math.round(score(route == null ? null : route.etaMinutes(),
					route == null ? null : route.distanceKm(), e.dbl("rating"), e.lng("done"), e.lng("recent")) * 1000)
					/ 1000.0);
			return out;
		}).sorted(Comparator.comparingDouble((Map<String, Object> m) -> (double) m.get("score")).reversed()).toList();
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
				+ "updated_at = now() WHERE id = ?", expert, days.pay(level, b), bookingId);
		bookingLog.status(bookingId, "ASSIGNED", admin);
		audit.record(admin, "JOB_ASSIGNED_BY_HAND", "booking", bookingId, expert.toString());
	}
}
