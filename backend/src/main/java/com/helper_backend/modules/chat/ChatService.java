package com.helper_backend.modules.chat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.modules.auth.service.RateLimiter;
import com.helper_backend.modules.configuration.ConfigurationService;
import com.helper_backend.modules.configuration.SettingCatalog;

/** Chat between the customer and the expert of one booking. Nobody else can read or write it. */
@Service
@Transactional
public class ChatService {

	private final Db db;
	private final RateLimiter limiter;

	private final ConfigurationService configuration;
	private final SettingCatalog settings;

	public ChatService(Db db, RateLimiter limiter, ConfigurationService configuration, SettingCatalog settings) {
		this.configuration = configuration;
		this.settings = settings;
		this.db = db;
		this.limiter = limiter;
	}

	@Transactional(readOnly = true)
	public Db.Row requireParticipant(UUID user, UUID bookingId) {
		return db.require("Booking", "SELECT status, customer_id, expert_id FROM bookings "
				+ "WHERE id = ? AND (customer_id = ? OR expert_id = ?)", bookingId, user, user);
	}

	@Transactional(readOnly = true)
	public List<Map<String, Object>> history(UUID user, UUID bookingId) {
		requireParticipant(user, bookingId);
		return db.json("SELECT id AS \"id\", sender_id = ? AS \"mine\", body AS \"body\", created_at AS \"sentAt\" "
				+ "FROM chat_messages WHERE booking_id = ? ORDER BY id LIMIT 500", user, bookingId);
	}

	/** Same shape as the live frames, for messages stored in the last while. */
	@Transactional(readOnly = true)
	public List<Map<String, Object>> recent(UUID bookingId, Duration window) {
		return db.rows("SELECT id, sender_id, body, created_at FROM chat_messages WHERE booking_id = ? "
				+ "AND created_at > now() - make_interval(secs => ?) ORDER BY id", bookingId, (double) window.toSeconds())
				.stream().map(r -> Map.<String, Object>of("id", r.lng("id"), "senderId", r.uuid("sender_id"),
						"body", r.str("body"), "sentAt", r.time("created_at")))
				.toList();
	}

	public Map<String, Object> send(UUID user, UUID bookingId, String body) {
		Db.Row b = requireParticipant(user, bookingId);
		if (!List.of("ASSIGNED", "ARRIVED", "IN_PROGRESS").contains(b.str("status"))) {
			throw new ApiException(ErrorCode.INVALID_STATE, "Chat is open only during a visit");
		}
		if (!settings.featureOn(configuration.current(), "chat", true)) {
			throw new ApiException(ErrorCode.INVALID_STATE, "Chat is switched off for now");
		}
		String text = body == null ? "" : body.trim();
		if (text.isEmpty() || text.length() > 1000) {
			throw new ApiException(ErrorCode.VALIDATION_FAILED, "Validation failed",
					Map.of("body", "Write up to 1000 characters"));
		}
		limiter.hit("chat", user.toString(), 60, Duration.ofMinutes(1));
		Db.Row saved = db.require("Message", "INSERT INTO chat_messages (booking_id, sender_id, body) "
				+ "VALUES (?, ?, ?) RETURNING id, created_at", bookingId, user, text);
		return Map.of("id", saved.lng("id"), "senderId", user, "body", text, "sentAt", saved.time("created_at"));
	}
}
