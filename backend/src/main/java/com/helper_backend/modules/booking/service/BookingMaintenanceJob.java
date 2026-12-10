package com.helper_backend.modules.booking.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.helper_backend.common.persistence.Db;
import com.helper_backend.config.RulesProperties;
import com.helper_backend.modules.visit.VisitService;

import java.time.Clock;
import com.helper_backend.modules.configuration.ConfigSnapshot;
import com.helper_backend.modules.configuration.ConfigurationService;
import com.helper_backend.modules.configuration.SettingCatalog;

/**
 * Self-healing: drops unpaid drafts, expires unanswered offers, and cancels with a full refund any
 * visit no expert could take. Each booking is handled in its own transaction; safe on many instances.
 */
@Component
public class BookingMaintenanceJob {

	private static final Logger log = LoggerFactory.getLogger(BookingMaintenanceJob.class);

	private final Db db;
	private final BookingService bookings;
	private final TransactionTemplate tx;
	private final Clock clock;

	private final RulesProperties business;
	private final VisitService visits;

	private final ConfigurationService configuration;
	private final SettingCatalog settings;

	public BookingMaintenanceJob(Db db, BookingService bookings, TransactionTemplate tx, Clock clock, RulesProperties business, VisitService visits,
			ConfigurationService configuration, SettingCatalog settings) {
		this.configuration = configuration;
		this.settings = settings;
		this.business = business;
		this.visits = visits;
		this.db = db;
		this.bookings = bookings;
		this.tx = tx;
		this.clock = clock;
	}

	@Scheduled(fixedDelayString = "${platform.maintenance-interval:60s}", initialDelayString = "30s")
	public void run() {
		var now = clock.instant();
		ConfigSnapshot config = configuration.current();
		db.update("UPDATE job_offers SET status = 'EXPIRED' WHERE status = 'PENDING' AND expires_at < ?", now);
		sweep("SELECT id FROM bookings WHERE status = 'PENDING_PAYMENT' AND created_at < ? LIMIT 100",
				now.minusSeconds(60L * config.get(settings.paymentWindowMinutes)), "PENDING_PAYMENT");
		sweep("SELECT id FROM bookings WHERE status = 'CONFIRMED' AND start_at < ? LIMIT 100",
				now.minusSeconds(60L * config.get(settings.unassignedTimeoutMinutes)), "CONFIRMED");
		// An instant visit nobody takes within the allocation window is refunded in full.
		sweep("SELECT id FROM bookings WHERE status = 'CONFIRMED' AND kind = 'INSTANT' AND updated_at < ? LIMIT 100",
				now.minusSeconds(config.get(settings.allocationTimeoutSeconds)), "CONFIRMED");
		visits.sweep();
		db.update("DELETE FROM location_history WHERE recorded_at < ?", now.minus(business.locationRetention()));
		db.update("DELETE FROM chat_messages c WHERE c.created_at < ? AND NOT EXISTS "
				+ "(SELECT 1 FROM complaints x WHERE x.booking_id = c.booking_id)", now.minus(business.chatRetention()));
		db.update("DELETE FROM idempotency_keys WHERE created_at < ?", now.minusSeconds(2 * 86_400));
	}

	private void sweep(String sql, java.time.Instant before, String expected) {
		for (Db.Row candidate : db.rows(sql, before)) {
			try {
				tx.executeWithoutResult(s -> db
						.find("SELECT * FROM bookings WHERE id = ? AND status = ? FOR UPDATE SKIP LOCKED",
								candidate.uuid("id"), expected)
						.ifPresent(b -> bookings.cancelLocked(b, null, 0,
								"CONFIRMED".equals(expected) ? b.num("total_paise") : 0)));
			} catch (RuntimeException e) {
				log.error("Maintenance failed for booking {}", candidate.uuid("id"), e);
			}
		}
	}
}
