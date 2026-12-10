package com.helper_backend.modules.auth.service;

import java.time.Clock;
import java.time.Duration;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.common.audit.Audit;
import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.common.util.PhoneNumbers;
import com.helper_backend.config.PlatformProperties;
import com.helper_backend.modules.auth.dto.AuthResponse;
import com.helper_backend.modules.auth.dto.OtpCodeRequest;
import com.helper_backend.modules.auth.service.TokenService.TokenPair;
import com.helper_backend.modules.user.domain.User;
import com.helper_backend.modules.user.domain.UserRole;
import com.helper_backend.modules.user.service.UserService;

/** Phone + OTP sign-in for the expert app and for administrators. */
@Service
public class StaffAuthService {

	private static final Duration HOUR = Duration.ofHours(1);

	private final UserService users;
	private final OtpService otp;
	private final TokenService tokens;
	private final RateLimiter limiter;
	private final Db db;
	private final Audit audit;
	private final PlatformProperties props;
	private final Clock clock;

	public StaffAuthService(UserService users, OtpService otp, TokenService tokens, RateLimiter limiter, Db db,
			Audit audit, PlatformProperties props, Clock clock) {
		this.users = users;
		this.otp = otp;
		this.tokens = tokens;
		this.limiter = limiter;
		this.db = db;
		this.audit = audit;
		this.props = props;
		this.clock = clock;
	}

	public boolean expertRegistered(String phone, String ip) {
		limiter.hit("wchk-ip", ip, 30, Duration.ofMinutes(10));
		limiter.hit("wchk-phone", phone, 10, Duration.ofMinutes(10));
		return db.count("SELECT count(*) FROM experts e JOIN users u ON u.id = e.user_id "
				+ "WHERE u.phone_e164 = ? AND e.profile_completed_at IS NOT NULL", PhoneNumbers.toE164(phone)) > 0;
	}

	@Transactional(noRollbackFor = ApiException.class)
	public AuthResponse verifyExpert(OtpCodeRequest req, String ip) {
		String phone = check(req, ip);
		var challenge = otp.verifyCode(phone, req.otp());
		User user = users.findByPhone(phone)
				.orElseGet(() -> users.createAccount(phone, UserRole.CUSTOMER, clock.instant()));
		requireActive(user);
		int created = db.update("INSERT INTO experts (user_id, code) VALUES (?, 'HC-' || nextval('expert_code_seq')) "
				+ "ON CONFLICT (user_id) DO NOTHING", user.getId());
		db.update("UPDATE expert_referrals SET status = 'Joined' WHERE phone_e164 = ? AND status = 'Invited'", phone);
		otp.consume(challenge);
		return respond(user, UserRole.HELPER, created == 1);
	}

	@Transactional(noRollbackFor = ApiException.class)
	public AuthResponse verifyAdmin(OtpCodeRequest req, String ip) {
		String phone = check(req, ip);
		var challenge = otp.verifyCode(phone, req.otp());
		boolean allowed = props.admin().phones().contains(req.phone());
		User user = users.findByPhone(phone).orElse(null);
		if (!allowed) {
			otp.consume(challenge);
			throw new ApiException(ErrorCode.FORBIDDEN, "Administrator access is not available for this number");
		}
		if (user == null) {
			user = users.createAccount(phone, UserRole.ADMIN, clock.instant());
		} else if (user.getRole() != UserRole.ADMIN) {
			user = users.promoteToAdmin(user.getId());
		}
		requireActive(user);
		otp.consume(challenge);
		audit.record(user.getId(), "ADMIN_SIGN_IN", "user", user.getId(), null);
		return respond(user, UserRole.ADMIN, false);
	}

	private String check(OtpCodeRequest req, String ip) {
		limiter.hit("ver-ip", ip, 60, HOUR);
		limiter.hit("ver-phone", req.phone(), 15, HOUR);
		return PhoneNumbers.toE164(req.phone());
	}

	private static void requireActive(User user) {
		if (!user.isActive()) {
			throw new ApiException(ErrorCode.FORBIDDEN, "This account is unavailable");
		}
	}

	private AuthResponse respond(User user, UserRole audience, boolean isNew) {
		TokenPair pair = tokens.issue(user, audience);
		return new AuthResponse(pair.accessToken(), pair.refreshToken(), "Bearer", pair.expiresInSeconds(), isNew,
				users.toResponse(user));
	}
}
