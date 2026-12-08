package com.helper_backend.modules.admin.controller;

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
import com.helper_backend.modules.admin.service.DispatchService;
import com.helper_backend.modules.ledger.LedgerService;
import com.helper_backend.modules.safety.SafetyService;
import com.helper_backend.modules.zone.ZoneService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Zones, manual assignment, complaints and the ledger. Role limits: AdminPermissionFilter. */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminOperationsController {

	public record Zone(@NotBlank @Size(max = 60) String name,
			@NotBlank @Pattern(regexp = "Mumbai|Navi Mumbai|Thane") String city,
			@DecimalMin("-90") @DecimalMax("90") double latitude,
			@DecimalMin("-180") @DecimalMax("180") double longitude,
			@DecimalMin("0.1") @DecimalMax("50") double radiusKm, boolean active) {
	}

	public record ExpertZones(@NotNull List<UUID> zoneIds) {
	}

	public record Assign(@NotNull UUID expertId) {
	}

	public record Resolution(boolean upheld, @NotBlank @Size(max = 500) String resolution, @Min(0) int refund) {
	}

	private final AdminService admin;
	private final DispatchService dispatch;
	private final ZoneService zones;
	private final SafetyService safety;
	private final LedgerService ledger;

	public AdminOperationsController(AdminService admin, DispatchService dispatch, ZoneService zones,
			SafetyService safety, LedgerService ledger) {
		this.admin = admin;
		this.dispatch = dispatch;
		this.zones = zones;
		this.safety = safety;
		this.ledger = ledger;
	}

	@GetMapping("/zones")
	public ApiResponse<List<Map<String, Object>>> zones(@AuthenticationPrincipal Jwt jwt) {
		caller(jwt);
		return ApiResponse.ok(zones.list());
	}

	@PutMapping("/zones")
	public ApiResponse<Void> saveZone(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Zone z) {
		zones.save(caller(jwt), z.name(), z.city(), z.latitude(), z.longitude(), z.radiusKm(), z.active());
		return ApiResponse.ok(null);
	}

	@PutMapping("/experts/{id}/zones")
	public ApiResponse<Void> expertZones(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody ExpertZones req) {
		zones.assign(caller(jwt), id, req.zoneIds());
		return ApiResponse.ok(null);
	}

	@GetMapping("/bookings/{id}/candidates")
	public ApiResponse<List<Map<String, Object>>> candidates(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		caller(jwt);
		return ApiResponse.ok(dispatch.candidates(id));
	}

	@PostMapping("/bookings/{id}/assign")
	public ApiResponse<Void> assign(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody Assign req) {
		dispatch.assign(caller(jwt), id, req.expertId());
		return ApiResponse.ok(null);
	}

	@GetMapping("/complaints")
	public ApiResponse<List<Map<String, Object>>> complaints(@AuthenticationPrincipal Jwt jwt) {
		caller(jwt);
		return ApiResponse.ok(safety.openComplaints());
	}

	@PutMapping("/complaints/{id}")
	public ApiResponse<Void> resolve(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody Resolution req) {
		safety.resolve(caller(jwt), id, req.upheld(), req.resolution(), req.refund());
		return ApiResponse.ok(null);
	}

	@GetMapping("/ledger/trial-balance")
	public ApiResponse<List<Map<String, Object>>> trialBalance(@AuthenticationPrincipal Jwt jwt) {
		caller(jwt);
		return ApiResponse.ok(ledger.trialBalance());
	}

	private UUID caller(Jwt jwt) {
		UUID id = CurrentUser.id(jwt);
		admin.guard(id);
		return id;
	}
}
