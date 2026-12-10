package com.helper_backend.modules.admin.dto;

import java.time.LocalDate;
import java.time.LocalTime;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** Request bodies of the operations API. Money is whole rupees. */
public final class AdminRequests {

	private AdminRequests() {
	}

	public record KycDecision(@NotNull @Pattern(regexp = "^(verified|rejected)$") String status,
			@Size(max = 200) String reason) {
	}

	public record UserStatusChange(@NotNull @Pattern(regexp = "^(ACTIVE|BLOCKED)$") String status) {
	}

	public record ExpertStatusChange(@NotNull @Pattern(regexp = "^(ACTIVE|SUSPENDED)$") String status) {
	}

	public record Escalation(@NotBlank @Size(max = 300) String note) {
	}

	public record CancelBooking(@NotBlank @Size(max = 200) String reason) {
	}

	public record LeaveDecision(@NotNull Boolean approved) {
	}

	public record OvertimeSlot(@NotNull LocalDate day, @NotNull LocalTime startTime, @NotNull LocalTime endTime,
			@NotNull @Positive @Max(100_000) Integer pay, @NotNull @Min(1) @Max(500) Integer capacity) {
	}

	public record Announcement(@NotNull @Pattern(regexp = "^(info|incentive)$") String kind,
			@NotBlank @Size(max = 100) String title, @NotBlank @Size(max = 500) String body) {
	}

	public record Hospital(@NotBlank @Size(max = 100) String name, @NotBlank @Size(max = 80) String area,
			@DecimalMin("-90") @DecimalMax("90") Double latitude,
			@DecimalMin("-180") @DecimalMax("180") Double longitude) {
	}

	public record Insurance(@NotNull @Pattern(regexp = "^(HEALTH|ACCIDENT)$") String kind,
			@NotBlank @Size(max = 40) String policyNo, @NotBlank @Size(max = 60) String plan,
			@NotNull @Positive @Max(100_000_000) Long cover, @NotNull LocalDate validTill) {
	}

	public record Reply(@NotBlank @Size(max = 1000) String body) {
	}

	public record Earning(@NotNull @Pattern(regexp = "^(INCENTIVE|REFERRAL|TIP|CASH_COLLECTED)$") String type,
			@NotNull @Positive @Max(1_000_000) Integer amount) {
	}

	public record Payout(@NotNull @Positive @Max(1_000_000) Integer amount) {
	}

	public record PayoutStatus(@NotNull @Pattern(regexp = "^(paid|failed)$") String status) {
	}
}
