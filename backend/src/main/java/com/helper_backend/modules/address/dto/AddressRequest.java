package com.helper_backend.modules.address.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Same minimum lengths as the app's address form. Coordinates are optional. */
public record AddressRequest(
		@NotBlank(message = "Label is required") @Size(max = 30) String label,
		@NotBlank(message = "House and street are required")
		@Size(min = 4, max = 160, message = "Enter at least 4 characters") String line1,
		@NotBlank(message = "Area and city are required")
		@Size(min = 4, max = 160, message = "Enter at least 4 characters") String line2,
		@DecimalMin("-90") @DecimalMax("90") Double latitude,
		@DecimalMin("-180") @DecimalMax("180") Double longitude) {
}
