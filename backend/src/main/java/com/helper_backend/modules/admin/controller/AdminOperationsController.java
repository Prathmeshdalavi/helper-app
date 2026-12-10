package com.helper_backend.modules.admin.controller;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.helper_backend.common.api.ApiResponse;
import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.security.CurrentUser;
import com.helper_backend.modules.admin.service.AdminService;
import com.helper_backend.modules.admin.service.DispatchService;
import com.helper_backend.modules.ledger.LedgerService;
import com.helper_backend.modules.safety.SafetyService;
import com.helper_backend.modules.visit.VisitService;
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
			@NotBlank @Pattern(regexp = "[A-Za-z][A-Za-z .'-]{1,39}") String city,
			@DecimalMin("-90") @DecimalMax("90") double latitude,
			@DecimalMin("-180") @DecimalMax("180") double longitude,
			@DecimalMin("0.1") @DecimalMax("50") double radiusKm, boolean active) {
	}

	public record Boundary(@Size(max = 100_000) String boundary) {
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
	private final VisitService visits;

	public AdminOperationsController(AdminService admin, DispatchService dispatch, ZoneService zones,
			SafetyService safety, LedgerService ledger, VisitService visits) {
		this.visits = visits;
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

	@GetMapping("/zones/{id}")
	public ApiResponse<Map<String, Object>> zone(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		caller(jwt);
		return ApiResponse.ok(zones.detail(id));
	}

	/** A GeoJSON Polygon, or null to return to the circle. A new outline is always provisional. */
	@PutMapping("/zones/{id}/boundary")
	public ApiResponse<Map<String, Object>> boundary(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody Boundary req) {
		zones.boundary(caller(jwt), id, req.boundary(), false);
		return ApiResponse.ok(zones.detail(id));
	}

	@PostMapping("/zones/{id}/boundary/approve")
	public ApiResponse<Map<String, Object>> approveBoundary(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@RequestAttribute(AdminPermissionFilter.ROLE) String role) {
		UUID caller = caller(jwt);
		if (!"SUPER_ADMIN".equals(role)) {
			throw new ApiException(ErrorCode.FORBIDDEN, "A super admin approves boundaries");
		}
		zones.approveBoundary(caller, id);
		return ApiResponse.ok(zones.detail(id));
	}

	/** Which zone an address would fall in, and how that was worked out. */
	@GetMapping("/zones/lookup")
	public ApiResponse<Map<String, Object>> lookup(@AuthenticationPrincipal Jwt jwt, @RequestParam double latitude,
			@RequestParam double longitude) {
		caller(jwt);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("zone", zones.zoneAt(latitude, longitude).orElse(null));
		out.put("serviceable", zones.serviceable(latitude, longitude));
		out.put("engine", zones.usesPostgis() ? "POSTGIS" : "APPLICATION");
		return ApiResponse.ok(out);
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

	@PostMapping("/bookings/{id}/reassign")
	public ApiResponse<Void> reassign(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody Reassign req) {
		dispatch.reassign(caller(jwt), id, req.expertId(), req.reason());
		return ApiResponse.ok(null);
	}

	@PostMapping("/bookings/{id}/reschedule")
	public ApiResponse<Void> reschedule(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody Move req) {
		visits.rescheduleByOperations(caller(jwt), id, req.startAt(), req.reason());
		return ApiResponse.ok(null);
	}

	/** No {@code expertId} puts the visit back in the queue. */
	public record Reassign(UUID expertId, @NotBlank @Size(max = 200) String reason) {
	}

	public record Move(@NotNull Instant startAt, @NotBlank @Size(max = 200) String reason) {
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
