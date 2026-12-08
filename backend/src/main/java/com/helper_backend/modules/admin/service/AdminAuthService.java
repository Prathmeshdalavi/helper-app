package com.helper_backend.modules.admin.service;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.common.audit.Audit;
import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.common.security.Crypto;
import com.helper_backend.common.util.Hashes;
import com.helper_backend.common.util.PhoneNumbers;
import com.helper_backend.config.AppProperties;
import com.helper_backend.modules.auth.service.RateLimiter;
import com.helper_backend.modules.user.domain.UserRole;
import com.helper_backend.modules.user.service.UserService;

/**
 * Administrator sign-in: email and password (Argon2id) plus an authenticator code, with a
 * server-side session that ends after 15 idle minutes. The first sign-in enrols the authenticator.
 */
@Service
public class AdminAuthService implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(AdminAuthService.class);
	private static final int MAX_FAILURES = 5;
	private static final Duration LOCKOUT = Duration.ofMinutes(15);
	private static final Duration SESSION_LIFETIME = Duration.ofHours(12);

	public static final Duration IDLE_TIMEOUT = Duration.ofMinutes(15);

	/** Either the tokens of a new session, or the secret still to be enrolled. */
	public record Result(Map<String, Object> body, String refreshToken) {
	}

	private final Db db;
	private final Crypto crypto;
	private final Audit audit;
	private final RateLimiter limiter;
	private final UserService users;
	private final JwtEncoder jwt;
	private final AppProperties app;
	private final Clock clock;
	private final PasswordEncoder passwords = Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
	private final String unknownAccountHash = passwords.encode(UUID.randomUUID().toString());

	@Value("${admin.approval-hold:24h}")
	private Duration approvalHold;
	@Value("${admin.bootstrap.email:}")
	private String bootstrapEmail;
	@Value("${admin.bootstrap.password:}")
	private String bootstrapPassword;
	@Value("${admin.bootstrap.phone:}")
	private String bootstrapPhone;

	public AdminAuthService(Db db, Crypto crypto, Audit audit, RateLimiter limiter, UserService users, JwtEncoder jwt,
			AppProperties app, Clock clock) {
		this.db = db;
		this.crypto = crypto;
		this.audit = audit;
		this.limiter = limiter;
		this.users = users;
		this.jwt = jwt;
		this.app = app;
		this.clock = clock;
	}

	/** Creates the first super admin from the environment, only while there is none. */
	@Override
	@Transactional
	public void run(ApplicationArguments args) {
		if (bootstrapEmail.isBlank() || db.count("SELECT count(*) FROM admin_accounts") > 0) {
			return;
		}
		create(bootstrapPhone, bootstrapEmail, bootstrapPassword, "SUPER_ADMIN");
		log.info("Created the first administrator from the environment");
	}

	@Transactional
	public UUID create(String phone, String email, String password, String role) {
		requireStrong(password);
		if (phone == null || !phone.matches(PhoneNumbers.NATIONAL_REGEX)) {
			throw new ApiException(ErrorCode.VALIDATION_FAILED, "Validation failed",
					Map.of("phone", "Enter a valid 10-digit mobile number"));
		}
		String e164 = PhoneNumbers.toE164(phone);
		UUID userId = db.find("SELECT id FROM users WHERE phone_e164 = ?", e164).map(r -> r.uuid("id"))
				.orElseGet(() -> users.createAccount(e164, UserRole.ADMIN, clock.instant()).getId());
		// An existing customer or expert number is never silently turned into an administrator.
		db.require("Administrator number", "SELECT id FROM users WHERE id = ? AND role = 'ADMIN'", userId);
		if (db.update("INSERT INTO admin_accounts (user_id, email, password_hash, admin_role) VALUES (?, ?, ?, ?) "
				+ "ON CONFLICT DO NOTHING", userId, email.trim().toLowerCase(Locale.ROOT), passwords.encode(password),
				role) == 0) {
			throw new ApiException(ErrorCode.CONFLICT, "That administrator already exists");
		}
		audit.record(userId, "ADMIN_CREATED", "user", userId, role);
		return userId;
	}

	@Transactional(noRollbackFor = ApiException.class)
	public Result login(String email, String password, String code, String clientIp) {
		limiter.hit("admin-ip", clientIp, 30, Duration.ofMinutes(15));
		var account = db.find("SELECT * FROM admin_accounts WHERE email = ? AND active FOR UPDATE",
				email.trim().toLowerCase(Locale.ROOT));
		Instant now = clock.instant();
		if (account.isEmpty()) {
			passwords.matches(password, unknownAccountHash); // same work whether or not the email exists
			throw invalid();
		}
		Db.Row a = account.get();
		UUID id = a.uuid("user_id");
		if (a.time("locked_until") != null && a.time("locked_until").isAfter(now)) {
			throw new ApiException(ErrorCode.RATE_LIMITED, "Too many attempts. Please try again later.");
		}
		if (!passwords.matches(password, a.str("password_hash"))) {
			fail(a, now);
			throw invalid();
		}
		String secret = a.str("totp_secret") == null ? null : decrypt(a.str("totp_secret"));
		if (code == null || code.isBlank()) {
			if (a.bool("totp_enabled")) {
				throw new ApiException(ErrorCode.UNAUTHORIZED, "Enter your authenticator code");
			}
			secret = Totp.newSecret();
			db.update("UPDATE admin_accounts SET totp_secret = ? WHERE user_id = ?", crypto.encryptText(secret), id);
			Map<String, Object> body = new LinkedHashMap<>();
			body.put("mfaSetupRequired", true);
			body.put("secret", secret);
			body.put("otpauthUrl", "otpauth://totp/Helper:" + a.str("email") + "?secret=" + secret + "&issuer=Helper");
			return new Result(body, null);
		}
		Long step = secret == null ? null : Totp.matchingStep(secret, code, now.getEpochSecond());
		// A code that already opened a session cannot be replayed.
		if (step == null || (a.get("last_totp_step") != null && step <= a.lng("last_totp_step"))) {
			fail(a, now);
			throw invalid();
		}
		db.update("UPDATE admin_accounts SET totp_enabled = true, last_totp_step = ?, failed_attempts = 0, "
				+ "locked_until = NULL WHERE user_id = ?", step, id);
		UUID session = UUID.randomUUID();
		String refresh = randomToken();
		db.update("INSERT INTO admin_sessions (id, user_id, refresh_hash, last_seen_at, expires_at) "
				+ "VALUES (?, ?, ?, ?, ?)", session, id, Hashes.sha256Hex(refresh), now, now.plus(SESSION_LIFETIME));
		audit.record(id, "ADMIN_SIGNED_IN", "admin_session", session, null);
		return new Result(tokens(id, session, a.str("admin_role")), refresh);
	}

	@Transactional
	public Result refresh(String refreshToken) {
		Instant now = clock.instant();
		Db.Row s = db.find("SELECT s.id, s.user_id, a.admin_role FROM admin_sessions s "
				+ "JOIN admin_accounts a ON a.user_id = s.user_id AND a.active WHERE s.refresh_hash = ? "
				+ "AND s.revoked_at IS NULL AND s.expires_at > ? AND s.last_seen_at > ? FOR UPDATE OF s",
				Hashes.sha256Hex(refreshToken == null ? "" : refreshToken), now, now.minus(IDLE_TIMEOUT))
				.orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED, "Please sign in again"));
		String next = randomToken();
		db.update("UPDATE admin_sessions SET refresh_hash = ?, last_seen_at = ? WHERE id = ?", Hashes.sha256Hex(next),
				now, s.uuid("id"));
		return new Result(tokens(s.uuid("user_id"), s.uuid("id"), s.str("admin_role")), next);
	}

	@Transactional
	public void logout(String refreshToken) {
		if (refreshToken != null) {
			db.update("UPDATE admin_sessions SET revoked_at = now() WHERE refresh_hash = ?",
					Hashes.sha256Hex(refreshToken));
		}
	}

	/** Marks the session used and returns the role, or null when it is idle, ended or disabled. */
	@Transactional
	public String touch(UUID session, UUID user) {
		Instant now = clock.instant();
		int live = db.update("UPDATE admin_sessions SET last_seen_at = ? WHERE id = ? AND user_id = ? "
				+ "AND revoked_at IS NULL AND expires_at > ? AND last_seen_at > ?", now, session, user, now,
				now.minus(IDLE_TIMEOUT));
		return live == 0 ? null
				: db.find("SELECT admin_role FROM admin_accounts WHERE user_id = ? AND active", user)
						.map(r -> r.str("admin_role")).orElse(null);
	}

	// ---------------------------------------------------------------- account management

	/** A login made or reset by someone else cannot approve anything for a while. */
	@Transactional
	public void holdApprovals(UUID user) {
		db.update("UPDATE admin_accounts SET approvals_blocked_until = ? WHERE user_id = ?",
				clock.instant().plus(approvalHold), user);
	}

	/** Role or active flag. Takes effect on the very next request, because every request re-reads them. */
	@Transactional
	public void update(UUID actor, UUID target, String role, Boolean active) {
		// Locks every super admin, so two of them cannot remove each other at the same moment.
		db.rows("SELECT user_id FROM admin_accounts WHERE admin_role = 'SUPER_ADMIN' ORDER BY user_id FOR UPDATE");
		requireStillSuper(actor);
		if (actor.equals(target)) {
			throw new ApiException(ErrorCode.INVALID_STATE, "Another super admin must change your own access");
		}
		Db.Row a = db.require("Administrator", "SELECT * FROM admin_accounts WHERE user_id = ? FOR UPDATE", target);
		String nextRole = role == null ? a.str("admin_role") : role;
		boolean nextActive = active == null ? a.bool("active") : active;
		db.update("UPDATE admin_accounts SET admin_role = ?, active = ? WHERE user_id = ?", nextRole, nextActive,
				target);
		if (!nextRole.equals(a.str("admin_role")) || !nextActive) {
			revokeAll(target);
		}
		audit.record(actor, "ADMIN_ACCESS_CHANGED", "user", target,
				a.str("admin_role") + " -> " + nextRole + (nextActive ? " active" : " disabled"));
	}

	/** New password, authenticator removed (enrolled again at next sign-in), every session ended. */
	@Transactional
	public void resetCredentials(UUID actor, UUID target, String password) {
		requireStillSuper(actor);
		if (actor.equals(target)) {
			throw new ApiException(ErrorCode.INVALID_STATE, "Change your own password instead");
		}
		requireStrong(password);
		if (db.update("UPDATE admin_accounts SET password_hash = ?, totp_secret = NULL, totp_enabled = false, "
				+ "last_totp_step = NULL, failed_attempts = 0, locked_until = NULL WHERE user_id = ?",
				passwords.encode(password), target) == 0) {
			throw new ApiException(ErrorCode.NOT_FOUND, "Administrator not found");
		}
		holdApprovals(target);
		revokeAll(target);
		audit.record(actor, "ADMIN_CREDENTIALS_RESET", "user", target, null);
	}

	@Transactional(noRollbackFor = ApiException.class)
	public void changePassword(UUID user, UUID currentSession, String current, String next) {
		limiter.hit("admin-password", user.toString(), 5, LOCKOUT);
		Db.Row a = db.require("Administrator",
				"SELECT password_hash FROM admin_accounts WHERE user_id = ? AND active FOR UPDATE", user);
		if (!passwords.matches(current, a.str("password_hash"))) {
			throw new ApiException(ErrorCode.VALIDATION_FAILED, "Validation failed",
					Map.of("currentPassword", "That is not your password"));
		}
		requireStrong(next);
		db.update("UPDATE admin_accounts SET password_hash = ? WHERE user_id = ?", passwords.encode(next), user);
		db.update("UPDATE admin_sessions SET revoked_at = now() WHERE user_id = ? AND revoked_at IS NULL "
				+ "AND id IS DISTINCT FROM ?", user, currentSession);
		audit.record(user, "ADMIN_PASSWORD_CHANGED", "user", user, null);
	}

	@Transactional(readOnly = true)
	public List<Map<String, Object>> sessions(UUID user) {
		return db.json("SELECT id AS \"id\", created_at AS \"createdAt\", last_seen_at AS \"lastSeenAt\", "
				+ "expires_at AS \"expiresAt\" FROM admin_sessions WHERE user_id = ? AND revoked_at IS NULL "
				+ "AND expires_at > ? AND last_seen_at > ? ORDER BY created_at DESC", user, clock.instant(),
				clock.instant().minus(IDLE_TIMEOUT));
	}

	@Transactional
	public void endSession(UUID user, UUID session) {
		if (db.update("UPDATE admin_sessions SET revoked_at = now() WHERE id = ? AND user_id = ? "
				+ "AND revoked_at IS NULL", session, user) == 0) {
			throw new ApiException(ErrorCode.NOT_FOUND, "Session not found");
		}
		audit.record(user, "ADMIN_SESSION_ENDED", "admin_session", session, null);
	}

	@Transactional
	public void endAllSessions(UUID actor, UUID target) {
		revokeAll(target);
		audit.record(actor, "ADMIN_SESSIONS_ENDED", "user", target, null);
	}

	private void revokeAll(UUID user) {
		db.update("UPDATE admin_sessions SET revoked_at = now() WHERE user_id = ? AND revoked_at IS NULL", user);
	}

	/** A super admin who was just demoted by another cannot finish a change that was already in flight. */
	private void requireStillSuper(UUID actor) {
		if (db.count("SELECT count(*) FROM admin_accounts WHERE user_id = ? "
				+ "AND (NOT active OR admin_role <> 'SUPER_ADMIN')", actor) > 0) {
			throw new ApiException(ErrorCode.FORBIDDEN, "Super admins only");
		}
	}

	private static void requireStrong(String password) {
		if (password == null || password.length() < 12) {
			throw new ApiException(ErrorCode.VALIDATION_FAILED, "Validation failed",
					Map.of("password", "Use at least 12 characters"));
		}
	}

	private void fail(Db.Row account, Instant now) {
		int failures = account.num("failed_attempts") + 1;
		db.update("UPDATE admin_accounts SET failed_attempts = ?, locked_until = ? WHERE user_id = ?",
				failures >= MAX_FAILURES ? 0 : failures, failures >= MAX_FAILURES ? now.plus(LOCKOUT) : null,
				account.uuid("user_id"));
	}

	private String decrypt(String stored) {
		return crypto.decryptText(stored);
	}

	private Map<String, Object> tokens(UUID user, UUID session, String role) {
		Instant now = clock.instant();
		JwtClaimsSet claims = JwtClaimsSet.builder()
				.issuer(app.jwt().issuer())
				.subject(user.toString())
				.issuedAt(now)
				.expiresAt(now.plus(app.jwt().accessTtl()))
				.claim("roles", List.of("ADMIN"))
				.claim("sid", session.toString())
				.build();
		String access = jwt.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
				.getTokenValue();
		return Map.of("accessToken", access, "expiresIn", app.jwt().accessTtl().toSeconds(), "adminRole", role);
	}

	private static String randomToken() {
		byte[] raw = new byte[32];
		new SecureRandom().nextBytes(raw);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
	}

	private static ApiException invalid() {
		return new ApiException(ErrorCode.UNAUTHORIZED, "Wrong email, password or code");
	}
}
