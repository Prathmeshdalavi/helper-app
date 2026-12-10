package com.helper_backend.modules.support.service;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.common.persistence.Db;
import com.helper_backend.modules.auth.service.RateLimiter;

@Service
@Transactional
public class SupportService {

	/** The acknowledgement the app shows after a customer writes. */
	static final String AUTO_REPLY = "Thanks for reaching out. A support agent will reply here shortly.";

	private final Db db;
	private final RateLimiter limiter;

	public SupportService(Db db, RateLimiter limiter) {
		this.db = db;
		this.limiter = limiter;
	}

	public List<Map<String, Object>> thread(UUID userId) {
		return db.json("SELECT id, sender, body, created_at AS \"createdAt\" FROM support_messages "
				+ "WHERE user_id = ? ORDER BY created_at, id", userId);
	}

	public List<Map<String, Object>> send(UUID userId, String body) {
		limiter.hit("support", userId.toString(), 30, Duration.ofHours(1));
		db.require("Account", "SELECT id FROM users WHERE id = ? FOR UPDATE", userId);
		db.update("INSERT INTO support_messages (user_id, sender, body) VALUES (?, 'CUSTOMER', ?)", userId, body);
		// One acknowledgement per waiting conversation, not one per message.
		long acknowledged = db.count("SELECT count(*) FROM support_messages WHERE user_id = ? AND sender <> 'CUSTOMER' "
				+ "AND created_at > now() - interval '12 hours'", userId);
		if (acknowledged == 0) {
			db.update("INSERT INTO support_messages (user_id, sender, body) VALUES (?, 'SYSTEM', ?)", userId, AUTO_REPLY);
		}
		return thread(userId);
	}
}
