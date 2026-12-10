package com.helper_backend.modules.privacy;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.helper_backend.common.api.ApiResponse;
import com.helper_backend.common.security.CurrentUser;
import com.helper_backend.modules.admin.service.AdminService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;

/** No app screen calls these yet; they are ready for one. */
@RestController
@RequestMapping("/api/v1")
public class PrivacyController {

	public record DeleteAccount(@NotBlank String otp) {
	}

	private final PrivacyService privacy;
	private final EncryptionMaintenance encryption;
	private final AdminService admins;

	public PrivacyController(PrivacyService privacy, EncryptionMaintenance encryption, AdminService admins) {
		this.privacy = privacy;
		this.encryption = encryption;
		this.admins = admins;
	}

	@GetMapping("/users/me/export")
	public ResponseEntity<ApiResponse<Map<String, Object>>> export(@AuthenticationPrincipal Jwt jwt) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore())
				.body(ApiResponse.ok(privacy.export(CurrentUser.id(jwt))));
	}

	@GetMapping("/users/me/deletion")
	public ApiResponse<Map<String, List<String>>> deletionCheck(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(Map.of("blockers", privacy.blockers(CurrentUser.id(jwt))));
	}

	/** Ask for a code with /auth/send-otp first. */
	@PostMapping("/users/me/deletion")
	public ApiResponse<Map<String, Object>> delete(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody DeleteAccount req) {
		return ApiResponse.ok(privacy.delete(CurrentUser.id(jwt), req.otp()));
	}

	/** Super administrators only (AdminPermissionFilter), after the encryption key has been changed. */
	@PostMapping("/admin/security/reencrypt")
	public ApiResponse<Map<String, Object>> reencrypt(@AuthenticationPrincipal Jwt jwt) {
		UUID admin = CurrentUser.id(jwt);
		admins.guard(admin);
		return ApiResponse.ok(encryption.moveToCurrentKey());
	}
}
