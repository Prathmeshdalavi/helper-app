package com.helper_backend.modules.visit;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.common.audit.Audit;
import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.modules.booking.service.BookingLog;
import com.helper_backend.modules.booking.service.BookingService;
import com.helper_backend.modules.booking.service.ScheduleRules;
import com.helper_backend.modules.configuration.ConfigContext;
import com.helper_backend.modules.configuration.ConfigSnapshot;
import com.helper_backend.modules.configuration.ConfigurationService;
import com.helper_backend.modules.configuration.SettingCatalog;
import com.helper_backend.modules.pricing.BookingTerms;
import com.helper_backend.modules.pricing.PricingService;
import com.helper_backend.modules.notification.NotificationService;
import com.helper_backend.modules.payment.dto.PayRequest;
import com.helper_backend.modules.payment.service.PaymentService;

/** Tips, rescheduling and no-shows. Each change locks the booking first. */
@Service
@Transactional
public class VisitService {

	private final Db db;
	private final BookingService bookings;
	private final BookingLog log;
	private final PaymentService payments;
	private final ScheduleRules schedule;
	private final NotificationService notifications;
	private final Audit audit;
	private final ConfigurationService configuration;
	private final SettingCatalog settings;
	private final PricingService pricing;
	private final Clock clock;

	@Autowired
	private EvidenceService evidence;

	public VisitService(Db db, BookingService bookings, BookingLog log, PaymentService payments, ScheduleRules schedule,
			NotificationService notifications, Audit audit, Clock clock, ConfigurationService configuration,
			SettingCatalog settings, PricingService pricing) {
		this.configuration = configuration;
		this.settings = settings;
		this.pricing = pricing;
		this.db = db;
		this.bookings = bookings;
		this.log = log;
		this.payments = payments;
		this.schedule = schedule;
		this.notifications = notifications;
		this.audit = audit;
		this.clock = clock;
	}

	/** One tip per visit; all of it goes to the expert. */
	public Map<String, Object> tip(UUID customer, UUID id, int rupees, PayRequest how) {
		Db.Row b = owned(customer, id);
		ConfigSnapshot config = configuration.current();
		int min = config.get(settings.tipMinPaise);
		int max = config.get(settings.tipMaxPaise);
		if (!"COMPLETED".equals(b.str("status"))
				|| b.time("completed_at").plus(Duration.ofDays(config.get(settings.tipWindowDays))).isBefore(clock.instant())) {
			throw new ApiException(ErrorCode.INVALID_STATE, "A tip can be added after a recent completed visit");
		}
		long paise = rupees * 100L;
		if (paise < min || paise > max) {
			throw new ApiException(ErrorCode.VALIDATION_FAILED, "Validation failed", Map.of("amount",
					"Between " + min / 100 + " and " + max / 100 + " rupees"));
		}
		if (db.count("SELECT count(*) FROM payments WHERE booking_id = ? AND purpose = 'TIP' AND status = 'SUCCEEDED'",
				id) > 0) {
			throw new ApiException(ErrorCode.CONFLICT, "This visit already has a tip");
		}
		return payments.charge(customer, "TIP", id, null, (int) paise, how, "Tip for " + b.str("service_title"));
	}

	/**
	 * One free change of time for a scheduled visit, until the same cut-off as free cancellation.
	 * Only slots with the same peak surcharge are accepted, so no money has to move.
	 */
	public Map<String, Object> reschedule(UUID customer, UUID id, Instant start) {
		Db.Row b = owned(customer, id);
		String status = b.str("status");
		if (!"SCHEDULED".equals(b.str("kind")) || !(status.equals("CONFIRMED") || status.equals("ASSIGNED"))) {
			throw new ApiException(ErrorCode.INVALID_STATE, "This booking cannot be rescheduled");
		}
		BookingTerms terms = pricing.terms(b);
		if (b.num("reschedule_count") >= terms.policy().rescheduleLimit()) {
			throw new ApiException(ErrorCode.INVALID_STATE, "This booking cannot be rescheduled again");
		}
		if (!clock.instant().isBefore(b.time("start_at").minusSeconds(60L * terms.policy().freeMinutes()))) {
			throw new ApiException(ErrorCode.INVALID_STATE, "It is too late to reschedule this visit");
		}
		requireSameSurchargeSlot(b, terms, start);
		move(b, start, customer, true, "JOB_RESCHEDULED");
		audit.record(customer, "BOOKING_RESCHEDULED", "booking", id, b.time("start_at") + " -> " + start);
		return bookings.get(customer, id);
	}

	/**
	 * Operations move a visit, for example after a call from the customer. The new time must be a
	 * bookable slot at the same surcharge; the customer's own allowance is not used up.
	 */
	public void rescheduleByOperations(UUID admin, UUID id, Instant start, String reason) {
		Db.Row b = db.require("Booking", "SELECT * FROM bookings WHERE id = ? FOR UPDATE", id);
		String status = b.str("status");
		if (!"SCHEDULED".equals(b.str("kind")) || !(status.equals("CONFIRMED") || status.equals("ASSIGNED"))) {
			throw new ApiException(ErrorCode.INVALID_STATE, "This booking cannot be rescheduled");
		}
		requireSameSurchargeSlot(b, pricing.terms(b), start);
		move(b, start, admin, false, "JOB_TIME_CHANGED");
		audit.record(admin, "BOOKING_RESCHEDULED_BY_OPS", "booking", id,
				b.time("start_at") + " -> " + start + ": " + reason);
	}

	private void requireSameSurchargeSlot(Db.Row b, BookingTerms terms, Instant start) {
		ConfigSnapshot config = configuration.current();
		ConfigContext where = pricing.context(b.str("service_title"), b.dbl("latitude"), b.dbl("longitude"));
		schedule.validateStart(config, where, start);
		if (schedule.surcharge(config, where, start, false) != terms.price().surchargePaise()) {
			throw new ApiException(ErrorCode.SLOT_UNAVAILABLE,
					"That time has a different price. Cancel and book it again.");
		}
	}

	/** Back to the queue at the new time; the expert who had it is told. */
	private void move(Db.Row b, Instant start, UUID actor, boolean countsAgainstLimit, String message) {
		UUID id = b.uuid("id");
		UUID expert = b.uuid("expert_id");
		db.update("DELETE FROM job_offers WHERE booking_id = ?", id);
		db.update("UPDATE bookings SET status = 'CONFIRMED', expert_id = NULL, expert_pay_paise = NULL, "
				+ "assigned_at = NULL, start_at = ?, reschedule_count = reschedule_count + ?, updated_at = now() "
				+ "WHERE id = ?", start, countsAgainstLimit ? 1 : 0, id);
		log.status(id, "CONFIRMED", actor);
		if (expert != null) {
			notifications.event(expert, message, b.str("service_title"), id, start.toString());
		}
	}

	/** The expert has waited at the door. The visit ends with the no-show charge. */
	public void customerNoShow(UUID expert, UUID id) {
		Db.Row b = db.require("Job", "SELECT * FROM bookings WHERE id = ? AND expert_id = ? FOR UPDATE", id, expert);
		if (!"ARRIVED".equals(b.str("status"))) {
			throw new ApiException(ErrorCode.INVALID_STATE, "The job is not at that step");
		}
		Instant from = b.time("arrived_at").isAfter(b.time("start_at")) ? b.time("arrived_at") : b.time("start_at");
		BookingTerms.Policy policy = pricing.terms(b).policy();
		if (clock.instant().isBefore(from.plus(Duration.ofMinutes(policy.customerNoShowWaitMinutes())))) {
			throw new ApiException(ErrorCode.INVALID_STATE,
					"Please wait " + policy.customerNoShowWaitMinutes() + " minutes before reporting this");
		}
		incident(id, expert, "CUSTOMER_NO_SHOW", expert);
		evidence.snapshot(b, "CUSTOMER_NO_SHOW", expert);
		int total = b.num("total_paise");
		int fee = (int) ((long) total * policy.customerNoShowBp() / 10_000);
		bookings.cancelLocked(b, expert, fee, total - fee);
	}

	/** The expert never came: either find another one or give all the money back. */
	public Map<String, Object> workerNoShow(UUID customer, UUID id, boolean replace) {
		Db.Row b = owned(customer, id);
		if (!"ASSIGNED".equals(b.str("status"))) {
			throw new ApiException(ErrorCode.INVALID_STATE, "This can be reported while the expert is on the way");
		}
		Instant promised = "SCHEDULED".equals(b.str("kind")) ? b.time("start_at")
				: b.time("assigned_at").plus(Duration.ofMinutes(b.numOrNull("eta_minutes") == null
						? configuration.current().get(settings.defaultEtaMinutes) : b.num("eta_minutes")));
		if (clock.instant().isBefore(promised.plus(Duration.ofMinutes(pricing.terms(b).policy().workerNoShowWaitMinutes())))) {
			throw new ApiException(ErrorCode.INVALID_STATE, "Your expert is not late enough to report yet");
		}
		UUID expert = b.uuid("expert_id");
		incident(id, expert, "WORKER_NO_SHOW", customer);
		evidence.snapshot(b, "WORKER_NO_SHOW", customer);
		if (!replace) {
			bookings.cancelLocked(b, customer, 0, b.num("total_paise"));
			return bookings.get(customer, id);
		}
		// The offer row stops the same expert being offered this visit again.
		db.update("INSERT INTO job_offers (booking_id, expert_id, status, pay_paise, expires_at) "
				+ "VALUES (?, ?, 'DECLINED', 0, now()) ON CONFLICT (booking_id, expert_id) DO UPDATE SET status = 'DECLINED'",
				id, expert);
		db.update("UPDATE bookings SET status = 'CONFIRMED', expert_id = NULL, expert_pay_paise = NULL, "
				+ "assigned_at = NULL, preferred_expert_id = NULL, start_at = greatest(start_at, now()), "
				+ "updated_at = now() WHERE id = ?", id);
		log.status(id, "CONFIRMED", customer);
		notifications.event(expert, "JOB_REMOVED", b.str("service_title"), id, "no-show");
		return bookings.get(customer, id);
	}

	@Transactional(readOnly = true)
	public List<Map<String, Object>> openIncidents() {
		return db.json("SELECT id AS \"id\", booking_id AS \"bookingId\", expert_id AS \"expertId\", kind AS \"kind\", "
				+ "note AS \"note\", created_at AS \"createdAt\" FROM booking_incidents WHERE resolved_at IS NULL "
				+ "ORDER BY created_at DESC LIMIT 200");
	}

	public void resolveIncident(UUID admin, UUID id) {
		if (db.update("UPDATE booking_incidents SET resolved_at = now(), resolved_by = ? WHERE id = ? "
				+ "AND resolved_at IS NULL", admin, id) == 0) {
			throw new ApiException(ErrorCode.NOT_FOUND, "Incident not found");
		}
		audit.record(admin, "INCIDENT_CLOSED", "incident", id, null);
	}

	/** Reminders before scheduled visits, and alerts for visits running far past their time. */
	public void sweep() {
		Instant now = clock.instant();
		ConfigSnapshot config = configuration.current();
		for (Db.Row b : db.rows("SELECT id, customer_id, expert_id, service_title, start_at FROM bookings "
				+ "WHERE kind = 'SCHEDULED' AND status IN ('CONFIRMED', 'ASSIGNED') AND start_at > ? AND start_at <= ? "
				+ "LIMIT 500", now, now.plus(Duration.ofMinutes(config.get(settings.reminderBeforeMinutes))))) {
			String mark = b.time("start_at").toString();
			notifications.event(b.uuid("customer_id"), "VISIT_REMINDER", b.str("service_title"), b.uuid("id"), mark);
			if (b.uuid("expert_id") != null) {
				notifications.event(b.uuid("expert_id"), "VISIT_REMINDER", b.str("service_title"), b.uuid("id"), mark);
			}
		}
		for (Db.Row b : db.rows("SELECT id, customer_id, expert_id, service_title FROM bookings "
				+ "WHERE status = 'IN_PROGRESS' AND started_at + make_interval(mins => minutes + extra_minutes) < ? "
				+ "AND NOT EXISTS (SELECT 1 FROM booking_incidents i WHERE i.booking_id = bookings.id "
				+ "AND i.kind = 'OVERDUE') LIMIT 200", now.minus(Duration.ofMinutes(config.get(settings.overdueAfterMinutes))))) {
			if (incident(b.uuid("id"), b.uuid("expert_id"), "OVERDUE", null)) {
				notifications.event(b.uuid("customer_id"), "VISIT_OVERDUE", b.str("service_title"), b.uuid("id"), "1");
				notifications.event(b.uuid("expert_id"), "VISIT_OVERDUE", b.str("service_title"), b.uuid("id"), "1");
			}
		}
	}

	private boolean incident(UUID booking, UUID expert, String kind, UUID by) {
		return db.update("INSERT INTO booking_incidents (booking_id, expert_id, kind, reported_by) "
				+ "VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING", booking, expert, kind, by) == 1;
	}

	private Db.Row owned(UUID customer, UUID id) {
		return db.require("Booking", "SELECT * FROM bookings WHERE id = ? AND customer_id = ? FOR UPDATE", id, customer);
	}
}
