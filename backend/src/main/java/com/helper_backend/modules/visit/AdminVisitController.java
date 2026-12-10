package com.helper_backend.modules.visit;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import com.helper_backend.common.storage.FileStore;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.helper_backend.common.api.ApiResponse;
import com.helper_backend.common.security.CurrentUser;
import com.helper_backend.modules.admin.service.AdminService;
import com.helper_backend.modules.coupon.CouponService;
import com.helper_backend.modules.onboarding.OnboardingService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** Coupons, incidents and onboarding for operations. Role limits: AdminPermissionFilter. */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminVisitController {

	public record Coupon(@NotBlank @Pattern(regexp = "[A-Za-z0-9]{3,20}") String code,
			@Min(1) @Max(100) Integer percent, @Min(1) @Max(100000) Integer flat,
			@Min(1) @Max(100000) Integer maxDiscount, @Min(0) @Max(100000) int minService, boolean firstBookingOnly,
			@Min(1) int perUserLimit, @Min(1) Integer totalLimit, Instant endsAt, boolean active, Boolean advertised) {
	}

	public record Checks(LocalDate dateOfBirth, Boolean addressProofVerified, Boolean livenessVerified,
			Boolean skillAssessed, Boolean trainingPassed, Boolean approved) {
	}

	@Autowired
	private EvidenceService evidence;
	private final AdminService admin;
	private final CouponService coupons;
	private final VisitService visits;
	private final OnboardingService onboarding;

	public AdminVisitController(AdminService admin, CouponService coupons, VisitService visits,
			OnboardingService onboarding) {
		this.admin = admin;
		this.coupons = coupons;
		this.visits = visits;
		this.onboarding = onboarding;
	}

	@GetMapping("/coupons")
	public ApiResponse<List<Map<String, Object>>> coupons(@AuthenticationPrincipal Jwt jwt) {
		caller(jwt);
		return ApiResponse.ok(coupons.list());
	}

	@PutMapping("/coupons")
	public ApiResponse<Void> saveCoupon(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Coupon c) {
		coupons.save(caller(jwt), c.code(), c.percent(), c.flat(), c.maxDiscount(), c.minService(),
				c.firstBookingOnly(), c.perUserLimit(), c.totalLimit(), c.endsAt(), c.active(),
				c.advertised());
		return ApiResponse.ok(null);
	}

	@GetMapping("/incidents")
	public ApiResponse<List<Map<String, Object>>> incidents(@AuthenticationPrincipal Jwt jwt) {
		caller(jwt);
		return ApiResponse.ok(visits.openIncidents());
	}

	@GetMapping("/incidents/{id}/evidence")
	public ApiResponse<List<Map<String, Object>>> evidence(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		return ApiResponse.ok(evidence.forAdmin(caller(jwt), id));
	}

	@GetMapping("/incidents/{id}/evidence/{evidenceId}/photo")
	public ResponseEntity<byte[]> evidencePhoto(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@PathVariable UUID evidenceId) {
		FileStore.StoredFile file = evidence.photoForAdmin(caller(jwt), id, evidenceId);
		return ResponseEntity.ok().cacheControl(CacheControl.noStore())
				.contentType(MediaType.parseMediaType(file.contentType())).header("X-Content-Type-Options", "nosniff")
				.body(file.bytes());
	}

	@PostMapping("/incidents/{id}/resolve")
	public ApiResponse<Void> resolve(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		visits.resolveIncident(caller(jwt), id);
		return ApiResponse.ok(null);
	}

	@GetMapping("/experts/{id}/onboarding")
	public ApiResponse<Map<String, Object>> onboarding(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		caller(jwt);
		return ApiResponse.ok(onboarding.view(id));
	}

	@PutMapping("/experts/{id}/onboarding")
	public ApiResponse<Map<String, Object>> record(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody Checks c) {
		onboarding.record(caller(jwt), id, c.dateOfBirth(), c.addressProofVerified(), c.livenessVerified(),
				c.skillAssessed(), c.trainingPassed(), c.approved());
		return ApiResponse.ok(onboarding.view(id));
	}

	@PutMapping("/experts/{id}/references/{referenceId}/verify")
	public ApiResponse<Void> verify(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@PathVariable UUID referenceId) {
		onboarding.verifyReference(caller(jwt), id, referenceId);
		return ApiResponse.ok(null);
	}

	@GetMapping("/kyc-reverification")
	public ApiResponse<List<Map<String, Object>>> due(@AuthenticationPrincipal Jwt jwt) {
		caller(jwt);
		return ApiResponse.ok(onboarding.reverificationDue());
	}

	private UUID caller(Jwt jwt) {
		UUID id = CurrentUser.id(jwt);
		admin.guard(id);
		return id;
	}
}
