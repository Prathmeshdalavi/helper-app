package com.helper_backend.modules.visit;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.multipart.MultipartFile;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.helper_backend.common.api.ApiResponse;
import com.helper_backend.common.idempotency.Idempotency;
import com.helper_backend.common.security.CurrentUser;
import com.helper_backend.common.util.PhoneNumbers;
import com.helper_backend.modules.notification.NotificationService;
import com.helper_backend.modules.onboarding.OnboardingService;
import com.helper_backend.modules.payment.dto.PayRequest;
import com.helper_backend.modules.receipt.ReceiptService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Tips, rescheduling, no-shows, receipts, sharing, check-ins, onboarding and preferences. The apps
 * have no screens for these yet. Customer and expert paths are role-limited in SecurityRules.
 */
@RestController
@RequestMapping("/api/v1")
public class VisitController {

	public record Tip(@NotNull @Positive Integer amount, @NotNull @Valid PayRequest payment) {
	}

	public record Reschedule(@NotNull Instant startAt) {
	}

	public record NoShow(@NotBlank @Pattern(regexp = "REPLACE|REFUND") String resolution) {
	}

	public record CheckIn(@NotNull Boolean safe, @Size(max = 200) String note) {
	}

	public record Shared(@NotBlank @Size(max = 64) String token) {
	}

	public record Preferences(@NotBlank @Pattern(regexp = "English|Hindi|Marathi") String language, boolean marketing) {
	}

	public record DateOfBirth(@NotNull @Past LocalDate dateOfBirth) {
	}

	public record Reference(@NotBlank @Size(min = 2, max = 60) String name,
			@NotBlank @Pattern(regexp = PhoneNumbers.NATIONAL_REGEX) String phone,
			@NotBlank @Size(max = 30) String relation) {
	}

	@Autowired
	private EvidenceService evidence;
	private final VisitService visits;
	private final SharingService sharing;
	private final ReceiptService receipts;
	private final OnboardingService onboarding;
	private final NotificationService notifications;
	private final Idempotency idempotency;

	public VisitController(VisitService visits, SharingService sharing, ReceiptService receipts,
			OnboardingService onboarding, NotificationService notifications, Idempotency idempotency) {
		this.visits = visits;
		this.sharing = sharing;
		this.receipts = receipts;
		this.onboarding = onboarding;
		this.notifications = notifications;
		this.idempotency = idempotency;
	}

	@PostMapping("/bookings/{id}/tip")
	public ApiResponse<Object> tip(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@RequestHeader(value = "Idempotency-Key", required = false) String key, @Valid @RequestBody Tip req) {
		UUID user = CurrentUser.id(jwt);
		return ApiResponse.ok(idempotency.run(user, "tip", key, List.of(id, req),
				() -> visits.tip(user, id, req.amount(), req.payment())));
	}

	@PostMapping("/bookings/{id}/reschedule")
	public ApiResponse<Map<String, Object>> reschedule(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody Reschedule req) {
		return ApiResponse.ok(visits.reschedule(CurrentUser.id(jwt), id, req.startAt()));
	}

	@PostMapping("/bookings/{id}/worker-no-show")
	public ApiResponse<Map<String, Object>> workerNoShow(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody NoShow req) {
		return ApiResponse.ok(visits.workerNoShow(CurrentUser.id(jwt), id, "REPLACE".equals(req.resolution())));
	}

	/** Optional photo for a report the caller has just made. No app screen sends one yet. */
	@PostMapping(path = "/bookings/{id}/worker-no-show/photos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public ApiResponse<Void> workerNoShowPhoto(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@RequestPart("file") MultipartFile file) {
		evidence.addPhoto(CurrentUser.id(jwt), id, "WORKER_NO_SHOW", file);
		return ApiResponse.ok(null);
	}

	@PostMapping(path = "/experts/me/jobs/{id}/customer-no-show/photos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public ApiResponse<Void> customerNoShowPhoto(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@RequestPart("file") MultipartFile file) {
		evidence.addPhoto(CurrentUser.id(jwt), id, "CUSTOMER_NO_SHOW", file);
		return ApiResponse.ok(null);
	}

	@GetMapping("/bookings/{id}/receipt")
	public ApiResponse<Map<String, Object>> receipt(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		return ApiResponse.ok(receipts.receipt(CurrentUser.id(jwt), id));
	}

	@PostMapping("/experts/me/jobs/{id}/customer-no-show")
	public ApiResponse<Void> customerNoShow(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		visits.customerNoShow(CurrentUser.id(jwt), id);
		return ApiResponse.ok(null);
	}

	@GetMapping("/experts/me/onboarding")
	public ApiResponse<Map<String, Object>> onboarding(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(onboarding.view(CurrentUser.id(jwt)));
	}

	@PutMapping("/experts/me/onboarding/date-of-birth")
	public ApiResponse<Map<String, Object>> dateOfBirth(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody DateOfBirth req) {
		onboarding.dateOfBirth(CurrentUser.id(jwt), req.dateOfBirth());
		return ApiResponse.ok(onboarding.view(CurrentUser.id(jwt)));
	}

	@PostMapping("/experts/me/onboarding/references")
	public ApiResponse<Map<String, Object>> reference(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody Reference req) {
		onboarding.addReference(CurrentUser.id(jwt), req.name(), req.phone(), req.relation());
		return ApiResponse.ok(onboarding.view(CurrentUser.id(jwt)));
	}

	@PostMapping("/safety/bookings/{id}/share")
	public ApiResponse<Map<String, Object>> share(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		return ApiResponse.ok(sharing.share(CurrentUser.id(jwt), id));
	}

	@DeleteMapping("/safety/bookings/{id}/share")
	public ApiResponse<Void> stopSharing(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		sharing.stopSharing(CurrentUser.id(jwt), id);
		return ApiResponse.ok(null);
	}

	@PostMapping("/safety/bookings/{id}/check-in")
	public ApiResponse<Void> checkIn(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody CheckIn req) {
		sharing.checkIn(CurrentUser.id(jwt), id, req.safe(), req.note());
		return ApiResponse.ok(null);
	}

	/** Open to the trusted person without an account. POST keeps the token out of access logs. */
	@PostMapping("/shared/visit")
	public ApiResponse<Map<String, Object>> shared(@Valid @RequestBody Shared req, HttpServletRequest http) {
		return ApiResponse.ok(sharing.shared(req.token(), http.getRemoteAddr()));
	}

	@PutMapping("/notifications/preferences")
	public ApiResponse<Void> preferences(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Preferences req) {
		notifications.preferences(CurrentUser.id(jwt), req.language(), req.marketing());
		return ApiResponse.ok(null);
	}
}
