package com.helper_backend.modules.booking.controller;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.helper_backend.common.api.ApiResponse;
import com.helper_backend.common.idempotency.Idempotency;
import com.helper_backend.common.security.CurrentUser;
import com.helper_backend.modules.booking.dto.BookingRequests;
import com.helper_backend.modules.booking.dto.CreateBookingRequest;
import com.helper_backend.modules.booking.service.BookingService;
import com.helper_backend.modules.payment.dto.PayRequest;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1")
public class BookingController {

	private final BookingService bookings;
	private final Idempotency idempotency;

	public BookingController(BookingService bookings, Idempotency idempotency) {
		this.bookings = bookings;
		this.idempotency = idempotency;
	}

	@GetMapping("/booking/availability")
	public ApiResponse<Map<String, Object>> availability(
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
		return ApiResponse.ok(bookings.availability(date));
	}

	@GetMapping("/booking/instant/availability")
	public ApiResponse<Map<String, Object>> instant() {
		return ApiResponse.ok(bookings.instantAvailability());
	}

	@GetMapping("/booking/extend-options")
	public ApiResponse<List<Map<String, Object>>> extendOptions() {
		return ApiResponse.ok(bookings.options("EXTEND"));
	}

	/** A price preview. It creates nothing; the booking is priced again when it is made. */
	@PostMapping("/bookings/quote")
	public ApiResponse<Map<String, Object>> quote(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody CreateBookingRequest req) {
		return ApiResponse.ok(bookings.quote(CurrentUser.id(jwt), req));
	}

	@PostMapping("/bookings")
	public ApiResponse<Object> create(@AuthenticationPrincipal Jwt jwt,
			@RequestHeader(value = "Idempotency-Key", required = false) String key,
			@Valid @RequestBody CreateBookingRequest req) {
		UUID user = CurrentUser.id(jwt);
		return ApiResponse.ok(idempotency.run(user, "booking", key, req, () -> bookings.create(user, req)));
	}

	@GetMapping("/bookings")
	public ApiResponse<List<Map<String, Object>>> list(@AuthenticationPrincipal Jwt jwt,
			@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
		return ApiResponse.ok(bookings.list(CurrentUser.id(jwt), page, size));
	}

	@GetMapping("/bookings/{id}")
	public ApiResponse<Map<String, Object>> get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		return ApiResponse.ok(bookings.get(CurrentUser.id(jwt), id));
	}

	@PostMapping("/bookings/{id}/pay")
	public ApiResponse<Object> pay(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@RequestHeader(value = "Idempotency-Key", required = false) String key,
			@Valid @RequestBody PayRequest req) {
		UUID user = CurrentUser.id(jwt);
		return ApiResponse.ok(idempotency.run(user, "pay", key, List.of(id, req), () -> bookings.pay(user, id, req)));
	}

	@PostMapping("/bookings/{id}/cancel")
	public ApiResponse<Map<String, Object>> cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		return ApiResponse.ok(bookings.cancel(CurrentUser.id(jwt), id));
	}

	@PostMapping("/bookings/{id}/extend")
	public ApiResponse<Object> extend(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@RequestHeader(value = "Idempotency-Key", required = false) String key,
			@Valid @RequestBody BookingRequests.Extend req) {
		UUID user = CurrentUser.id(jwt);
		return ApiResponse.ok(
				idempotency.run(user, "extend", key, List.of(id, req), () -> bookings.extend(user, id, req)));
	}

	@PostMapping("/bookings/{id}/rating")
	public ApiResponse<Map<String, Object>> rate(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody BookingRequests.Rating req) {
		return ApiResponse.ok(bookings.rate(CurrentUser.id(jwt), id, req));
	}

	@PutMapping("/bookings/{id}/favourite")
	public ApiResponse<Map<String, Object>> favourite(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody BookingRequests.Favourite req) {
		return ApiResponse.ok(bookings.favouriteBooking(CurrentUser.id(jwt), id, req.value()));
	}

	@GetMapping("/customers/me/experts")
	public ApiResponse<List<Map<String, Object>>> experts(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(bookings.experts(CurrentUser.id(jwt)));
	}

	@PutMapping("/customers/me/experts/{expertId}/favourite")
	public ApiResponse<List<Map<String, Object>>> favouriteExpert(@AuthenticationPrincipal Jwt jwt,
			@PathVariable UUID expertId, @Valid @RequestBody BookingRequests.Favourite req) {
		return ApiResponse.ok(bookings.favouriteExpert(CurrentUser.id(jwt), expertId, req.value()));
	}
}
