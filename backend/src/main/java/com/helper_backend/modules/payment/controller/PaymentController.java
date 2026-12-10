package com.helper_backend.modules.payment.controller;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.helper_backend.common.api.ApiResponse;
import com.helper_backend.common.idempotency.Idempotency;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.common.security.CurrentUser;
import com.helper_backend.modules.auth.service.RateLimiter;
import com.helper_backend.modules.payment.dto.PayRequest;
import com.helper_backend.modules.payment.service.PaymentService;
import com.helper_backend.modules.payment.service.WalletService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

@RestController
@RequestMapping("/api/v1")
public class PaymentController {

	/** Whole rupees, same limits as the wallet screen. */
	public record TopUpRequest(
			@NotNull @Min(value = 50, message = "Enter an amount from 50 to 10000")
			@Max(value = 10000, message = "Enter an amount from 50 to 10000") Integer amount,
			@NotNull @Valid PayRequest payment) {
	}

	public record SandboxResult(boolean success) {
	}

	private final PaymentService payments;
	private final WalletService wallet;
	private final Idempotency idempotency;
	private final RateLimiter limiter;
	private final Db db;

	public PaymentController(PaymentService payments, WalletService wallet, Idempotency idempotency,
			RateLimiter limiter, Db db) {
		this.payments = payments;
		this.wallet = wallet;
		this.idempotency = idempotency;
		this.limiter = limiter;
		this.db = db;
	}

	@GetMapping("/wallet")
	public ApiResponse<Map<String, Object>> wallet(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(wallet.view(CurrentUser.id(jwt)));
	}

	@PostMapping("/wallet/topups")
	public ApiResponse<Object> topUp(@AuthenticationPrincipal Jwt jwt,
			@RequestHeader(value = "Idempotency-Key", required = false) String key,
			@Valid @RequestBody TopUpRequest req) {
		UUID user = CurrentUser.id(jwt);
		limiter.hit("topup", user.toString(), 20, Duration.ofHours(1));
		wallet.requireTopUpEnabled();
		return ApiResponse.ok(idempotency.run(user, "topup", key, req,
				() -> payments.charge(user, "TOPUP", null, null, req.amount() * 100, req.payment(), null)));
	}

	@GetMapping("/payments/{id}")
	public ApiResponse<Map<String, Object>> payment(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		return ApiResponse.ok(payments.view(CurrentUser.id(jwt), id));
	}

	@PostMapping("/payments/{id}/sandbox-complete")
	public ApiResponse<Map<String, Object>> sandbox(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@RequestBody SandboxResult result) {
		return ApiResponse.ok(payments.sandboxComplete(CurrentUser.id(jwt), id, result.success()));
	}

	@PostMapping("/payments/webhook")
	public ApiResponse<Void> webhook(@RequestHeader(value = "X-Timestamp", defaultValue = "") String timestamp,
			@RequestHeader(value = "X-Signature", defaultValue = "") String signature, @RequestBody String body) {
		payments.webhook(timestamp, signature, body);
		return ApiResponse.ok(null);
	}

	@GetMapping("/refunds")
	public ApiResponse<List<Map<String, Object>>> refunds(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(db.json("SELECT r.id, b.code AS \"bookingCode\", b.service_title AS \"serviceTitle\", "
				+ "r.amount_paise AS \"amountPaise\", r.destination, r.status, r.created_at AS \"createdAt\" "
				+ "FROM refunds r LEFT JOIN bookings b ON b.id = r.booking_id WHERE r.user_id = ? "
				+ "ORDER BY r.created_at DESC LIMIT 100", CurrentUser.id(jwt)));
	}
}
