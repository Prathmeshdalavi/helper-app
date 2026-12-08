package com.helper_backend.modules.notification;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.common.persistence.Db;
import com.helper_backend.common.provider.Providers;

/**
 * Stored notification history plus a transactional outbox: the row is written with the change that
 * caused it, and delivery is retried separately. A dedupe key stops repeats.
 * Texts are English; Hindi and Marathi wording still has to be supplied.
 */
@Service
@Transactional
public class NotificationService {

	private static final int MAX_ATTEMPTS = 5;

	private static final Map<String, String> BOOKING_TEXT = Map.of(
			"CONFIRMED", "Your booking is confirmed.",
			"ASSIGNED", "An expert has accepted your booking.",
			"ARRIVED", "Your expert has arrived.",
			"IN_PROGRESS", "Your visit has started.",
			"COMPLETED", "Your visit is complete.",
			"CANCELLED", "The booking was cancelled.");

	private final Db db;
	private final Providers.Push push;
	private final Clock clock;

	public NotificationService(Db db, Providers.Push push, Clock clock) {
		this.db = db;
		this.push = push;
		this.clock = clock;
	}

	/** Tells the customer, and the expert too when a visit is given or taken away. */
	public void bookingStatus(UUID bookingId, String status) {
		String text = BOOKING_TEXT.get(status);
		if (text == null) {
			return;
		}
		db.find("SELECT customer_id, expert_id, service_title FROM bookings WHERE id = ?", bookingId).ifPresent(b -> {
			add(b.uuid("customer_id"), "BOOKING_" + status, b.str("service_title"), text, bookingId);
			if (b.uuid("expert_id") != null && (status.equals("ASSIGNED") || status.equals("CANCELLED"))) {
				add(b.uuid("expert_id"), "JOB_" + status, b.str("service_title"),
						status.equals("ASSIGNED") ? "This visit is yours." : text, bookingId);
			}
		});
	}

	public void add(UUID user, String type, String title, String body, UUID bookingId) {
		UUID id = UUID.randomUUID();
		int added = db.update("INSERT INTO notifications (id, user_id, type, title, body, booking_id, dedupe_key) "
				+ "VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT (dedupe_key) DO NOTHING", id, user, type, title, body,
				bookingId, type + ":" + bookingId + ":" + user);
		if (added == 1) {
			db.update("INSERT INTO notification_outbox (notification_id, channel) VALUES (?, 'PUSH')", id);
		}
	}

	@Transactional(readOnly = true)
	public List<Map<String, Object>> history(UUID user) {
		return db.json("SELECT id AS \"id\", type AS \"type\", title AS \"title\", body AS \"body\", "
				+ "booking_id AS \"bookingId\", read_at IS NOT NULL AS \"read\", created_at AS \"createdAt\" "
				+ "FROM notifications WHERE user_id = ? ORDER BY created_at DESC LIMIT 100", user);
	}

	public void markAllRead(UUID user) {
		db.update("UPDATE notifications SET read_at = now() WHERE user_id = ? AND read_at IS NULL", user);
	}

	public void registerDevice(UUID user, String token, String platform) {
		db.update("INSERT INTO device_tokens (token, user_id, platform) VALUES (?, ?, ?) "
				+ "ON CONFLICT (token) DO UPDATE SET user_id = excluded.user_id, platform = excluded.platform, "
				+ "updated_at = now()", token, user, platform);
	}

	public void removeDevice(UUID user, String token) {
		db.update("DELETE FROM device_tokens WHERE token = ? AND user_id = ?", token, user);
	}

	/** Delivers what is due. Safe on several instances because rows are claimed with SKIP LOCKED. */
	@Scheduled(fixedDelayString = "${platform.outbox-interval:15s}", initialDelayString = "20s")
	public void deliver() {
		var due = db.rows("""
				SELECT o.id, o.attempts, n.user_id, n.title, n.body FROM notification_outbox o
				  JOIN notifications n ON n.id = o.notification_id
				 WHERE o.status = 'PENDING' AND o.next_attempt_at <= ?
				 ORDER BY o.next_attempt_at LIMIT 100 FOR UPDATE OF o SKIP LOCKED
				""", clock.instant());
		for (Db.Row row : due) {
			String error = "No push provider is configured";
			boolean sent = false;
			try {
				sent = push.send(row.uuid("user_id"), row.str("title"), row.str("body")).accepted();
			} catch (RuntimeException e) {
				error = e.getClass().getSimpleName();
			}
			int attempts = row.num("attempts") + 1;
			if (sent) {
				db.update("UPDATE notification_outbox SET status = 'SENT', attempts = ?, sent_at = now(), "
						+ "last_error = NULL WHERE id = ?", attempts, row.uuid("id"));
			} else {
				db.update("UPDATE notification_outbox SET status = ?, attempts = ?, next_attempt_at = ?, "
						+ "last_error = ? WHERE id = ?", attempts >= MAX_ATTEMPTS ? "FAILED" : "PENDING", attempts,
						clock.instant().plus(Duration.ofSeconds(30L << attempts)), error, row.uuid("id"));
			}
		}
	}
}
