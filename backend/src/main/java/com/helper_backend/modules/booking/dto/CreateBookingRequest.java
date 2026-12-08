package com.helper_backend.modules.booking.dto;

import java.time.Instant;
import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * What the customer picked. There is deliberately no price field: the server prices the visit.
 * {@code startAt} is required for SCHEDULED and ignored for INSTANT.
 */
public record CreateBookingRequest(
		@NotNull(message = "Booking kind is required")
		@Pattern(regexp = "^(SCHEDULED|INSTANT)$", message = "Kind must be SCHEDULED or INSTANT") String kind,
		@NotBlank(message = "Service is required") @Size(max = 80) String serviceTitle,
		@NotNull(message = "Duration is required") Integer minutes,
		Instant startAt,
		UUID preferredExpertId,
		UUID addressId,
		@Size(max = 20) String couponCode) {
}
