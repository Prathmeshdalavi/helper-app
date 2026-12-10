package com.helper_backend.modules.auth.service;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.config.AppProperties;
import com.helper_backend.modules.auth.domain.OtpChallenge;
import com.helper_backend.modules.auth.dto.SendOtpResponse;
import com.helper_backend.modules.auth.repository.OtpChallengeRepository;

/** Issues and checks one-time passcodes. Never logs or returns the code. */
@Service
public class OtpService {

	/** Digits in a code. The apps have four boxes today, so only dev and test use 4. */
	@Value("${security.otp.length:6}")
	private int length = 4; // the initialiser only applies outside Spring

	@Value("${security.otp.lockout:15m}")
	private Duration lockout = Duration.ofMinutes(15);

	private final OtpChallengeRepository challenges;
	private final OtpHasher hasher;
	private final SmsSender sms;
	private final AppProperties props;
	private final Clock clock;
	private final SecureRandom random = new SecureRandom();

	/** Absent only in unit tests, which have no database. */
	@Autowired(required = false)
	private TransactionTemplate tx;

	public OtpService(OtpChallengeRepository challenges, OtpHasher hasher, SmsSender sms,
			AppProperties props, Clock clock) {
		this.challenges = challenges;
		this.hasher = hasher;
		this.sms = sms;
		this.props = props;
		this.clock = clock;
	}

	/**
	 * Creates a fresh challenge (invalidating any older one) and sends it. If delivery
	 * fails the whole transaction rolls back, so no unusable challenge is left behind.
	 */
	/**
	 * The challenge is committed first and the message sent afterwards, so a slow SMS provider holds no
	 * database transaction. If sending fails the new challenge is removed and the caller may retry.
	 */
	public SendOtpResponse issue(String phoneE164) {
		Pending pending = tx == null ? prepare(phoneE164) : tx.execute(status -> prepare(phoneE164));
		try {
			sms.sendOtp(phoneE164, pending.code());
		} catch (RuntimeException e) {
			challenges.delete(pending.challenge());
			throw e;
		}
		return new SendOtpResponse((int) props.otp().resendCooldown().toSeconds(), (int) props.otp().ttl().toSeconds());
	}

	private record Pending(OtpChallenge challenge, String code) {
	}

	private Pending prepare(String phoneE164) {
		Instant now = clock.instant();
		Duration cooldown = props.otp().resendCooldown();

		challenges.findFirstByPhoneE164OrderByCreatedAtDesc(phoneE164).ifPresent(last -> {
			// Too many wrong codes: no new code until the lockout has passed.
			if (last.getLockedAt() != null && now.isBefore(last.getLockedAt().plus(lockout))) {
				long wait = Math.max(1, Duration.between(now, last.getLockedAt().plus(lockout)).toSeconds());
				throw new ApiException(ErrorCode.RATE_LIMITED, "Too many incorrect attempts. Please try again later.",
						Map.of("retryAfterSeconds", String.valueOf(wait)));
			}
			// The database keeps microseconds and rounds, so the last code can look a fraction of a microsecond
			// newer than this request's clock reading. Treat that as "just now", not as "in the future".
			Duration since = Duration.between(last.getCreatedAt(), now);
			if (since.isNegative()) {
				since = Duration.ZERO;
			}
			if (since.compareTo(cooldown) < 0) {
				long wait = Math.max(1, cooldown.minus(since).toSeconds() + 1);
				throw new ApiException(ErrorCode.RATE_LIMITED, "Please wait before requesting another OTP.",
						Map.of("retryAfterSeconds", String.valueOf(wait)));
			}
		});

		challenges.invalidateActive(phoneE164, now);
		String code = String.format("%0" + length + "d", random.nextInt((int) Math.pow(10, length)));
		return new Pending(challenges.save(new OtpChallenge(phoneE164, hasher.hash(phoneE164, code),
				now.plus(props.otp().ttl()), props.otp().maxAttempts())), code);
	}

	/**
	 * Checks a submitted code against the live challenge, under a row lock. Returns the
	 * challenge when the code is right; the caller consumes it once the sign-in succeeds.
	 * Failed attempts are committed (noRollbackFor) so they always count.
	 */
	@Transactional(noRollbackFor = ApiException.class)
	public OtpChallenge verifyCode(String phoneE164, String code) {
		Instant now = clock.instant();
		OtpChallenge challenge = challenges.findActiveForUpdate(phoneE164)
				.orElseThrow(() -> new ApiException(ErrorCode.OTP_EXPIRED,
						"OTP expired or not requested. Please request a new one."));

		if (!now.isBefore(challenge.getExpiresAt())) {
			challenge.expire();
			throw new ApiException(ErrorCode.OTP_EXPIRED, "OTP expired. Please request a new one.");
		}

		if (!hasher.matches(phoneE164, code, challenge.getCodeHash())) {
			challenge.registerFailedAttempt();
			if (challenge.getAttempts() >= challenge.getMaxAttempts()) {
				challenge.lock(now);
				throw new ApiException(ErrorCode.OTP_LOCKED,
						"Too many incorrect attempts. Please request a new OTP.");
			}
			throw new ApiException(ErrorCode.OTP_INVALID, "Incorrect OTP. Please try again.",
					Map.of("remainingAttempts",
							String.valueOf(challenge.getMaxAttempts() - challenge.getAttempts())));
		}
		return challenge;
	}

	@Transactional
	public void consume(OtpChallenge challenge) {
		challenge.consume();
	}
}
