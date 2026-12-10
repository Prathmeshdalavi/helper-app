package com.helper_backend.modules.admin.controller;

import java.util.LinkedHashMap;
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
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.helper_backend.common.api.ApiResponse;
import com.helper_backend.common.security.CurrentUser;
import com.helper_backend.modules.admin.service.AdminAuthService;
import com.helper_backend.modules.admin.service.AdminService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** The signed-in administrator, and (super admins) other administrators' access. */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminAccountController {

	public record Access(
			@Pattern(regexp = "SUPER_ADMIN|OPERATIONS|FINANCE|VERIFICATION|SUPPORT|MARKETING|AUDITOR") String role,
			Boolean active) {
	}

	public record Reset(@NotBlank @Size(max = 128) String password) {
	}

	public record ChangePassword(@NotBlank @Size(max = 128) String currentPassword,
			@NotBlank @Size(max = 128) String newPassword) {
	}

	private final AdminAuthService auth;
	private final AdminService admin;

	public AdminAccountController(AdminAuthService auth, AdminService admin) {
		this.auth = auth;
		this.admin = admin;
	}

	@GetMapping("/me")
	public ApiResponse<Map<String, Object>> me(@AuthenticationPrincipal Jwt jwt,
			@RequestAttribute(AdminPermissionFilter.ROLE) String role) {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("id", caller(jwt));
		out.put("role", role);
		out.put("permissions", AdminPermissions.of(role));
		return ApiResponse.ok(out);
	}

	@GetMapping("/me/sessions")
	public ApiResponse<List<Map<String, Object>>> sessions(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(auth.sessions(caller(jwt)));
	}

	@DeleteMapping("/me/sessions/{id}")
	public ApiResponse<Void> endSession(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		auth.endSession(caller(jwt), id);
		return ApiResponse.ok(null);
	}

	@PostMapping("/me/password")
	public ApiResponse<Void> password(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ChangePassword req) {
		String session = jwt.getClaimAsString("sid");
		auth.changePassword(caller(jwt), session == null ? null : UUID.fromString(session), req.currentPassword(),
				req.newPassword());
		return ApiResponse.ok(null);
	}

	/** The role and permission matrix, for building the dashboard's menu. */
	@GetMapping("/accounts/roles")
	public ApiResponse<Map<String, Object>> roles(@AuthenticationPrincipal Jwt jwt) {
		caller(jwt);
		Map<String, Object> out = new LinkedHashMap<>();
		AdminPermissions.ROLES.forEach(r -> out.put(r, AdminPermissions.of(r)));
		return ApiResponse.ok(out);
	}

	@PutMapping("/accounts/{id}")
	public ApiResponse<Void> access(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody Access req) {
		auth.update(caller(jwt), id, req.role(), req.active());
		return ApiResponse.ok(null);
	}

	@PostMapping("/accounts/{id}/reset-credentials")
	public ApiResponse<Void> reset(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody Reset req) {
		auth.resetCredentials(caller(jwt), id, req.password());
		return ApiResponse.ok(null);
	}

	@DeleteMapping("/accounts/{id}/sessions")
	public ApiResponse<Void> endAll(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		auth.endAllSessions(caller(jwt), id);
		return ApiResponse.ok(null);
	}

	private UUID caller(Jwt jwt) {
		UUID id = CurrentUser.id(jwt);
		admin.guard(id);
		return id;
	}
}
