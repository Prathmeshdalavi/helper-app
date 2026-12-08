package com.helper_backend.modules.notification;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.common.persistence.Db;
import com.helper_backend.common.provider.Providers;
import com.helper_backend.common.security.Crypto;
import com.helper_backend.modules.auth.service.SmsSender;

/**
 * Stored notification history plus a transactional outbox: the row is written with the change that
 * caused it, and delivery is retried separately. A dedupe key stops repeats.
 * Texts are sent in English, Hindi or Marathi; the Hindi and Marathi wording needs a native review.
 * Service names are the catalogue names and are not translated.
 */
@Service
@Transactional
public class NotificationService {

	private static final int MAX_ATTEMPTS = 5;
	/** How long a claimed batch is left alone before another try is allowed. */
	private static final Duration LEASE = Duration.ofMinutes(5);

	/** Message key to text in English, Hindi and Marathi, in that order. */
	private static final Map<String, List<String>> TEXT = Map.ofEntries(
			Map.entry("BOOKING_CONFIRMED", List.of("Your booking is confirmed.",
					"आपकी बुकिंग पक्की हो गई है।",
					"तुमचे बुकिंग निश्चित झाले आहे.")),
			Map.entry("BOOKING_ASSIGNED", List.of("An expert has accepted your booking.",
					"एक्सपर्ट ने आपकी बुकिंग स्वीकार कर ली है।",
					"तज्ज्ञाने तुमचे बुकिंग स्वीकारले आहे.")),
			Map.entry("BOOKING_ARRIVED", List.of("Your expert has arrived.",
					"आपका एक्सपर्ट पहुँच गया है।",
					"तुमचे तज्ज्ञ पोहोचले आहेत.")),
			Map.entry("BOOKING_IN_PROGRESS", List.of("Your visit has started.",
					"आपकी विज़िट शुरू हो गई है।",
					"तुमची भेट सुरू झाली आहे.")),
			Map.entry("BOOKING_COMPLETED", List.of("Your visit is complete.",
					"आपकी विज़िट पूरी हो गई है।",
					"तुमची भेट पूर्ण झाली आहे.")),
			Map.entry("BOOKING_CANCELLED", List.of("The booking was cancelled.",
					"बुकिंग रद्द कर दी गई है।",
					"बुकिंग रद्द करण्यात आले आहे.")),
			Map.entry("JOB_ASSIGNED", List.of("This visit is yours.",
					"यह विज़िट आपकी है।",
					"ही भेट तुमची आहे.")),
			Map.entry("JOB_CANCELLED", List.of("The booking was cancelled.",
					"बुकिंग रद्द कर दी गई है।",
					"बुकिंग रद्द करण्यात आले आहे.")),
			Map.entry("JOB_RESCHEDULED", List.of("The customer moved this visit to another time.",
					"ग्राहक ने विज़िट का समय बदल दिया है।",
					"ग्राहकाने भेटीची वेळ बदलली आहे.")),
			Map.entry("JOB_REMOVED", List.of("This visit was given to someone else.",
					"यह विज़िट किसी और को दे दी गई है।",
					"ही भेट दुसऱ्याला देण्यात आली आहे.")),
			Map.entry("VISIT_REMINDER", List.of("Your visit starts soon.",
					"आपकी विज़िट जल्द शुरू होगी।",
					"तुमची भेट लवकरच सुरू होईल.")),
			Map.entry("VISIT_OVERDUE", List.of("This visit is running late. Please confirm you are safe.",
					"विज़िट तय समय से ज़्यादा चल रही है। कृपया बताएँ कि आप सुरक्षित हैं।",
					"भेट ठरलेल्या वेळेपेक्षा जास्त चालू आहे. तुम्ही सुरक्षित आहात ते कळवा.")));

	private static final List<String> LANGUAGES = List.of("English", "Hindi", "Marathi");

	private final Db db;
	private final Providers.Push push;
	private final Clock clock;

	private final SmsSender sms;
	private final Crypto crypto;

	public NotificationService(Db db, Providers.Push push, SmsSender sms, Crypto crypto, Clock clock) {
		this.sms = sms;
		this.crypto = crypto;
		this.db = db;
		this.push = push;
		this.clock = clock;
	}

	/** Tells the customer, and the expert too when a visit is given or taken away. */
	public void bookingStatus(UUID bookingId, String status) {
		if (!TEXT.containsKey("BOOKING_" + status)) {
			return;
		}
		db.find("SELECT customer_id, expert_id, service_title FROM bookings WHERE id = ?", bookingId).ifPresent(b -> {
			// A visit can reach the same state again after a change of expert or time.
			String time = String.valueOf(db.count("SELECT count(*) FROM booking_status_history WHERE booking_id = ? "
					+ "AND status = ?", bookingId, status));
			event(b.uuid("customer_id"), "BOOKING_" + status, b.str("service_title"), bookingId, time);
			if (b.uuid("expert_id") != null && (status.equals("ASSIGNED") || status.equals("CANCELLED"))) {
				event(b.uuid("expert_id"), "JOB_" + status, b.str("service_title"), bookingId, time);
			}
		});
	}

	/** Stores one message in the person's language; the same occurrence is never stored twice. */
	public void event(UUID user, String type, String title, UUID bookingId, String occurrence) {
		String language = db.find("SELECT coalesce((SELECT language FROM notification_preferences WHERE user_id = u.id), "
				+ "(SELECT language FROM experts WHERE user_id = u.id), 'English') AS language FROM users u WHERE u.id = ?",
				user).map(r -> r.str("language")).orElse("English");
		String body = TEXT.get(type).get(Math.max(0, LANGUAGES.indexOf(language)));
		UUID id = UUID.randomUUID();
		int added = db.update("INSERT INTO notifications (id, user_id, type, title, body, booking_id, dedupe_key) "
				+ "VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT (dedupe_key) DO NOTHING", id, user, type, title, body,
				bookingId, type + ":" + bookingId + ":" + user + ":" + occurrence);
		if (added == 1) {
			db.update("INSERT INTO notification_outbox (notification_id, channel) VALUES (?, 'PUSH')", id);
		}
	}

	public void preferences(UUID user, String language, boolean marketing) {
		db.update("INSERT INTO notification_preferences (user_id, language, marketing) VALUES (?, ?, ?) "
				+ "ON CONFLICT (user_id) DO UPDATE SET language = excluded.language, marketing = excluded.marketing, "
				+ "updated_at = now()", user, language, marketing);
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

	/**
	 * Delivers what is due, outside any database transaction. A short update claims a batch and pushes
	 * its next attempt past the lease, so a slow provider holds no locks, other servers skip the batch,
	 * and a crash only delays it. Delivery is at least once.
	 */
	@Scheduled(fixedDelayString = "${platform.outbox-interval:15s}", initialDelayString = "20s")
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	public void deliver() {
		Instant now = clock.instant();
		for (Db.Row row : db.rows("""
				UPDATE notification_outbox o SET attempts = o.attempts + 1, next_attempt_at = ?
				  FROM notifications n
				 WHERE n.id = o.notification_id AND o.id IN (SELECT id FROM notification_outbox
				       WHERE status = 'PENDING' AND next_attempt_at <= ?
				       ORDER BY next_attempt_at LIMIT 20 FOR UPDATE SKIP LOCKED)
				RETURNING o.id, o.attempts, n.user_id, n.title, n.body
				""", now.plus(LEASE), now)) {
			String error = "No push provider is configured";
			boolean sent = false;
			try {
				sent = push.send(row.uuid("user_id"), row.str("title"), row.str("body")).accepted();
			} catch (RuntimeException e) {
				error = e.getClass().getSimpleName();
			}
			finish("notification_outbox", row, sent, error);
		}
		for (Db.Row row : db.rows("""
				UPDATE sms_outbox SET attempts = attempts + 1, next_attempt_at = ?
				 WHERE id IN (SELECT id FROM sms_outbox WHERE status = 'PENDING' AND next_attempt_at <= ?
				       ORDER BY next_attempt_at LIMIT 20 FOR UPDATE SKIP LOCKED)
				RETURNING id, attempts, phone_enc, message
				""", now.plus(LEASE), now)) {
			String error = null;
			try {
				sms.sendMessage(crypto.decryptText(row.str("phone_enc")), row.str("message"));
			} catch (RuntimeException e) {
				error = e.getClass().getSimpleName();
			}
			finish("sms_outbox", row, error == null, error);
			// The number is not needed once the message has gone or been given up on.
			db.update("UPDATE sms_outbox SET phone_enc = NULL WHERE id = ? AND status <> 'PENDING'", row.uuid("id"));
		}
	}

	/** Matching on the attempt number stops a worker whose lease ran out from overwriting a newer try. */
	private void finish(String table, Db.Row row, boolean sent, String error) {
		int attempts = row.num("attempts");
		if (sent) {
			db.update("UPDATE " + table + " SET status = 'SENT', sent_at = now(), last_error = NULL "
					+ "WHERE id = ? AND attempts = ?", row.uuid("id"), attempts);
		} else {
			db.update("UPDATE " + table + " SET status = ?, next_attempt_at = ?, last_error = ? "
					+ "WHERE id = ? AND attempts = ?", attempts >= MAX_ATTEMPTS ? "FAILED" : "PENDING",
					clock.instant().plus(Duration.ofSeconds(30L << attempts)), error, row.uuid("id"), attempts);
		}
	}
}
