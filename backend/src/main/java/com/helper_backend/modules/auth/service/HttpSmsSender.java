package com.helper_backend.modules.auth.service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.util.PhoneNumbers;

import tools.jackson.databind.ObjectMapper;

/**
 * Production delivery through an SMS relay: POSTs {"to","message"} with a bearer token. No vendor is
 * chosen yet; point it at a provider adapter, or replace the body mapping once one is (in India the
 * message text must also be a DLT-registered template). Codes are never logged.
 */
public class HttpSmsSender implements SmsSender {

	private static final Logger log = LoggerFactory.getLogger(HttpSmsSender.class);
	private static final int ATTEMPTS = 3;

	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
	private final URI url;
	private final String token;
	private final String otpTemplate;
	private final ObjectMapper json;

	public HttpSmsSender(URI url, String token, String otpTemplate, ObjectMapper json) {
		if (token == null || token.isBlank()) {
			throw new IllegalStateException("app.sms.http.token (env SMS_HTTP_TOKEN) is required");
		}
		if (!otpTemplate.contains("{code}")) {
			throw new IllegalStateException("The OTP message template must contain {code}");
		}
		this.url = url;
		this.token = token;
		this.otpTemplate = otpTemplate;
		this.json = json;
	}

	@Override
	public void sendOtp(String phoneE164, String code) {
		sendMessage(phoneE164, otpTemplate.replace("{code}", code));
	}

	@Override
	public void sendMessage(String phoneE164, String text) {
		HttpRequest request = HttpRequest.newBuilder(url)
				.timeout(Duration.ofSeconds(5))
				.header("Authorization", "Bearer " + token)
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(
						json.writeValueAsString(Map.of("to", phoneE164, "message", text))))
				.build();
		for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
			try {
				int status = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
				if (status / 100 == 2) {
					return;
				}
				log.warn("SMS relay answered {} for {} (attempt {})", status, PhoneNumbers.mask(phoneE164), attempt);
				if (status < 500) {
					break; // a rejected request will not succeed on retry
				}
			} catch (java.net.ConnectException e) {
				// Nothing reached the relay, so retrying cannot send the message twice.
				log.warn("SMS relay unreachable (attempt {})", attempt);
			} catch (IOException e) {
				log.warn("SMS relay call failed: {}", e.getClass().getSimpleName());
				break; // it may have been accepted; do not send twice
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				break;
			}
			pause(attempt);
		}
		throw new ApiException(ErrorCode.SMS_UNAVAILABLE, "SMS delivery is not available right now");
	}

	private static void pause(int attempt) {
		try {
			Thread.sleep(200L * attempt);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}
}
