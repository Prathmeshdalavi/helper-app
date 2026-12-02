package com.helper_backend.common.security;

import java.util.UUID;

import org.springframework.security.oauth2.jwt.Jwt;

import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;

/** The caller is always taken from the verified token, never from a request field. */
public final class CurrentUser {

	private CurrentUser() {
	}

	public static UUID id(Jwt jwt) {
		try {
			return UUID.fromString(jwt.getSubject());
		} catch (IllegalArgumentException | NullPointerException e) {
			throw new ApiException(ErrorCode.UNAUTHORIZED, "Authentication required");
		}
	}
}
