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
 * Texts are sent in English, Hindi or Marathi; the Hindi and Marathi wording needs a native review.
 * Service names are the catalogue names and are not translated.
 */
@Service
@Transactional
public class NotificationService {

	private static final int MAX_ATTEMPTS = 5;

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

	public NotificationService(Db db, Providers.Push push, Clock clock) {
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
