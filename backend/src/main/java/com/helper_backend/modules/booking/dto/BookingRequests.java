package com.helper_backend.modules.booking.dto;

import com.helper_backend.modules.payment.dto.PayRequest;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public final class BookingRequests {

	private BookingRequests() {
	}

	public record Extend(@NotNull Integer minutes, @NotNull @Valid PayRequest payment) {
	}

	/** {@code extraStar} is only accepted together with five stars. */
	public record Rating(@NotNull @Min(1) @Max(5) Integer stars, boolean extraStar, Boolean favourite) {
	}

	public record Favourite(@NotNull Boolean value) {
	}
}
