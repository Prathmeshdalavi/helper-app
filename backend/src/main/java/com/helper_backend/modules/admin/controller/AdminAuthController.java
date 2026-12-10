package com.helper_backend.modules.admin.controller;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.helper_backend.common.api.ApiResponse;
import com.helper_backend.common.security.CurrentUser;
import com.helper_backend.modules.admin.service.AdminAuthService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** The refresh token only ever travels in an HttpOnly, SameSite=Strict cookie. */
@RestController
public class AdminAuthController {

	private static final String COOKIE = "admin_refresh";
	private static final String PATH = "/api/v1/auth/admin";

	public record Login(@NotBlank @Size(max = 254) String email, @NotBlank @Size(max = 128) String password,
			@Size(max = 6) String code) {
	}

	public record NewAdmin(@NotBlank String phone, @NotBlank @Size(max = 254) String email,
			@NotBlank @Size(max = 128) String password,
			@NotBlank @Pattern(regexp = "SUPER_ADMIN|OPERATIONS|FINANCE|VERIFICATION|SUPPORT|MARKETING|AUDITOR") String role) {
	}

	private final AdminAuthService auth;
	private final boolean secureCookie;

	public AdminAuthController(AdminAuthService auth, Environment env) {
		this.auth = auth;
		this.secureCookie = !env.getProperty("admin.insecure-cookie", Boolean.class, false);
	}

	@PostMapping(PATH + "/login")
	public ResponseEntity<ApiResponse<Map<String, Object>>> login(@Valid @RequestBody Login req,
			HttpServletRequest http) {
		return respond(auth.login(req.email(), req.password(), req.code(), http.getRemoteAddr()));
	}

	@PostMapping(PATH + "/refresh")
	public ResponseEntity<ApiResponse<Map<String, Object>>> refresh(
			@CookieValue(name = COOKIE, required = false) String token) {
		return respond(auth.refresh(token));
	}

	@PostMapping(PATH + "/logout")
	public ResponseEntity<ApiResponse<Void>> logout(@CookieValue(name = COOKIE, required = false) String token) {
		auth.logout(token);
		return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO)).body(ApiResponse.ok(null));
	}

	/** Super admins only: enforced by the admin permission filter. */
	@PostMapping("/api/v1/admin/accounts")
	public ApiResponse<Map<String, Object>> create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody NewAdmin req) {
		CurrentUser.id(jwt);
		UUID id = auth.create(req.phone(), req.email(), req.password(), req.role());
		auth.holdApprovals(id);
		return ApiResponse.ok(Map.of("id", id));
	}

	private ResponseEntity<ApiResponse<Map<String, Object>>> respond(AdminAuthService.Result result) {
		var response = ResponseEntity.ok();
		if (result.refreshToken() != null) {
			response.header(HttpHeaders.SET_COOKIE, cookie(result.refreshToken(), Duration.ofHours(12)));
		}
		return response.body(ApiResponse.ok(result.body()));
	}

	private String cookie(String value, Duration age) {
		return ResponseCookie.from(COOKIE, value).httpOnly(true).secure(secureCookie).sameSite("Strict").path(PATH)
				.maxAge(age).build().toString();
	}
}
