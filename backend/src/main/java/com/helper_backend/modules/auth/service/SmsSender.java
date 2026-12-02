package com.helper_backend.modules.auth.service;

/** Delivers an OTP to a phone. A real provider is not integrated yet. */
public interface SmsSender {

	void sendOtp(String phoneE164, String code);

	/** A plain transactional message (for example a referral invite). */
	default void sendMessage(String phoneE164, String text) {
		throw new com.helper_backend.common.exception.ApiException(
				com.helper_backend.common.exception.ErrorCode.SMS_UNAVAILABLE, "SMS delivery is not available right now");
	}
}
