package com.helper_backend.modules.visit;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.common.audit.Audit;
import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.modules.configuration.ConfigurationService;
import com.helper_backend.modules.configuration.SettingCatalog;
import com.helper_backend.common.util.Hashes;
import com.helper_backend.modules.auth.service.RateLimiter;

/** Sharing a visit with a trusted person, and "are you safe" check-ins. */
@Service
@Transactional
public class SharingService {

	private static final Logger log = LoggerFactory.getLogger(SharingService.class);
	private static final Duration LIFETIME = Duration.ofHours(24);
	private static final Duration LOCATION_FRESH = Duration.ofMinutes(5);
	private static final List<String> LIVE = List.of("ASSIGNED", "ARRIVED", "IN_PROGRESS");

	private final Db db;
	private final Audit audit;
	private final RateLimiter limiter;
	private final Clock clock;
	private final SecureRandom random = new SecureRandom();

	private final ConfigurationService configuration;
	private final SettingCatalog settings;

	public SharingService(Db db, Audit audit, RateLimiter limiter, Clock clock, ConfigurationService configuration,
			SettingCatalog settings) {
		this.configuration = configuration;
		this.settings = settings;
		this.db = db;
		this.audit = audit;
		this.limiter = limiter;
		this.clock = clock;
	}

	/** The token is returned once; only its hash is stored. */
	public Map<String, Object> share(UUID user, UUID bookingId) {
		Db.Row b = participant(user, bookingId);
		if (!settings.featureOn(configuration.current(), "visit-sharing", true)) {
			throw new ApiException(ErrorCode.INVALID_STATE, "Visit sharing is switched off for now");
		}
		if (!"CONFIRMED".equals(b.str("status")) && !LIVE.contains(b.str("status"))) {
			throw new ApiException(ErrorCode.INVALID_STATE, "Only an upcoming or live visit can be shared");
		}
		limiter.hit("share", user.toString(), 20, Duration.ofHours(1));
		byte[] bytes = new byte[24];
		random.nextBytes(bytes);
		String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		Instant expires = clock.instant().plus(LIFETIME);
		db.update("INSERT INTO trip_shares (token_hash, booking_id, created_by, expires_at) VALUES (?, ?, ?, ?)",
				Hashes.sha256Hex(token), bookingId, user, expires);
		audit.record(user, "VISIT_SHARED", "booking", bookingId, null);
		return Map.of("token", token, "expiresAt", expires);
	}

	public void stopSharing(UUID user, UUID bookingId) {
		db.update("UPDATE trip_shares SET revoked_at = now() WHERE booking_id = ? AND created_by = ? "
				+ "AND revoked_at IS NULL", bookingId, user);
	}

	/** What a trusted person sees: no address, no phone numbers, and location only while live. */
	public Map<String, Object> shared(String token, String clientIp) {
		limiter.hit("shared-ip", clientIp, 120, Duration.ofMinutes(15));
		Db.Row b = db.require("Shared visit", """
				SELECT b.status, b.service_title, b.start_at, u.full_name, e.latitude, e.longitude, e.location_at
				  FROM trip_shares s JOIN bookings b ON b.id = s.booking_id
				  LEFT JOIN experts e ON e.user_id = b.expert_id
				  LEFT JOIN users u ON u.id = b.expert_id
				 WHERE s.token_hash = ? AND s.revoked_at IS NULL AND s.expires_at > ?
				""", Hashes.sha256Hex(token), clock.instant());
		boolean live = LIVE.contains(b.str("status"));
		boolean fresh = live && b.time("location_at") != null
				&& b.time("location_at").isAfter(clock.instant().minus(LOCATION_FRESH));
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("service", b.str("service_title"));
		out.put("status", b.str("status"));
		out.put("startAt", b.time("start_at"));
		out.put("expert", live && b.str("full_name") != null ? b.str("full_name").split("\\s+")[0] : null);
		out.put("latitude", fresh ? b.dbl("latitude") : null);
		out.put("longitude", fresh ? b.dbl("longitude") : null);
		return out;
	}

	/** An "I am not safe" answer opens an incident for the safety desk. */
	public void checkIn(UUID user, UUID bookingId, boolean safe, String note) {
		Db.Row b = participant(user, bookingId);
		if (!LIVE.contains(b.str("status"))) {
			throw new ApiException(ErrorCode.INVALID_STATE, "Check-ins are open only during a visit");
		}
		audit.record(user, safe ? "CHECK_IN_SAFE" : "CHECK_IN_UNSAFE", "booking", bookingId, null);
		if (safe) {
			return;
		}
		db.update("INSERT INTO booking_incidents (booking_id, expert_id, kind, reported_by, note) "
				+ "VALUES (?, ?, 'UNSAFE_CHECK_IN', ?, ?) ON CONFLICT DO NOTHING", bookingId, b.uuid("expert_id"), user, note);
		db.update("INSERT INTO safety_events (expert_id, kind, reason, booking_id) VALUES (?, 'CHECK_IN_ALERT', ?, ?)",
				b.uuid("expert_id"), user.equals(b.uuid("expert_id")) ? "expert" : "customer", bookingId);
		log.error("Unsafe check-in on booking {}", bookingId);
	}

	private Db.Row participant(UUID user, UUID bookingId) {
		return db.require("Booking", "SELECT * FROM bookings WHERE id = ? AND (customer_id = ? OR expert_id = ?)",
				bookingId, user, user);
	}
}
