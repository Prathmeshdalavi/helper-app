package com.helper_backend.modules.user.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Matches the customer app edit profile sheet. Omitted fields are not changed. */
public record UpdateProfileRequest(
		@Size(min = 2, max = 60, message = "Name must be 2 to 60 characters")
		@Pattern(regexp = "^[^0-9]*$", message = "Name cannot contain digits")
		String name,
		@Size(max = 254, message = "Email is too long")
		@Pattern(regexp = "^$|^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$", message = "Enter a valid email address")
		String email,
		@Pattern(regexp = "^(Male|Female|Other)$", message = "Gender must be Male, Female or Other")
		String gender) {
}
