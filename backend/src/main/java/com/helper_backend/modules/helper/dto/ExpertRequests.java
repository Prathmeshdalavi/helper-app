package com.helper_backend.modules.helper.dto;

import java.time.LocalDate;
import java.util.List;

import com.helper_backend.common.util.PhoneNumbers;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** Request bodies of the worker app, with the same limits its forms apply. */
public final class ExpertRequests {

	private ExpertRequests() {
	}

	public record Profile(
			@NotBlank @Size(min = 2, max = 60, message = "Name must be 2 to 60 characters")
			@Pattern(regexp = "^[^0-9]*$", message = "Name cannot contain digits") String name,
			@NotBlank @Size(min = 2, max = 80, message = "Enter your area") String area,
			@NotEmpty(message = "Pick at least one skill") List<@Pattern(
					regexp = "^(mopping|dusting|dishes|chopping|surfaces|bathroom|laundry|fridge|tidying)$",
					message = "Unknown skill") String> skills) {

		public Profile {
			skills = skills == null ? null : skills.stream().distinct().toList();
		}
	}

	public record Language(@NotNull @Pattern(regexp = "^(English|Hindi|Marathi|Kannada|Tamil|Telugu)$",
			message = "Unsupported language") String language) {
	}

	public record Availability(@NotNull Boolean online) {
	}

	public record Location(@NotNull @DecimalMin("-90") @DecimalMax("90") Double latitude,
			@NotNull @DecimalMin("-180") @DecimalMax("180") Double longitude,
			@DecimalMin("0") Double accuracyMeters) {
	}

	public record StartCode(@NotNull @Pattern(regexp = "^[0-9]{4}$", message = "Enter the 4 digit code") String code) {
	}

	public record Tasks(@NotNull @Size(max = 20) List<@NotBlank String> doneTasks) {
	}

	public record Complete(@Pattern(regexp = "^[0-9]{4}$", message = "Enter the 4 digit code") String checkOutCode) {
	}

	public record ExtensionAnswer(@NotNull Boolean approve) {
	}

	public record Stars(@NotNull @jakarta.validation.constraints.Min(1) @jakarta.validation.constraints.Max(5)
			Integer stars) {
	}

	public record PayoutAccount(@NotNull @Pattern(regexp = "^(UPI|BANK)$", message = "Choose UPI or bank") String kind,
			@Size(max = 80) String upiId, @Size(max = 18) String accountNumber, @Size(max = 11) String ifsc) {
	}

	/** Whole rupees. */
	public record EarlyPayout(@NotNull @Positive @jakarta.validation.constraints.Max(1_000_000) Integer amount) {
	}

	public record Attendance(@NotNull Boolean present) {
	}

	public record Leave(@NotNull LocalDate from, @NotNull LocalDate to,
			@NotNull @Pattern(regexp = "^(Period leave|Sick|Family|Other)$", message = "Unknown reason") String reason) {
	}

	public record Emergency(@NotBlank @Size(max = 60) String reason) {
	}

	public record Sos(@DecimalMin("-90") @DecimalMax("90") Double latitude,
			@DecimalMin("-180") @DecimalMax("180") Double longitude) {
	}

	public record Order(@NotBlank @Size(max = 20) String itemId) {
	}

	public record Referral(@NotBlank @Size(max = 60) String name,
			@NotNull @Pattern(regexp = PhoneNumbers.NATIONAL_REGEX, message = "Enter a valid 10-digit mobile number")
			String phone) {
	}

	public record Nominee(@NotBlank @Size(max = 60) String name,
			@NotNull @Pattern(regexp = "^(Spouse|Child|Parent|Sibling)$", message = "Unknown relation") String relation) {
	}
}
