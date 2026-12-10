package com.helper_backend.modules.auth.controller;

import java.util.Map;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.helper_backend.common.api.ApiResponse;
import com.helper_backend.modules.auth.dto.AuthResponse;
import com.helper_backend.modules.auth.dto.CheckPhoneRequest;
import com.helper_backend.modules.auth.dto.OtpCodeRequest;
import com.helper_backend.modules.auth.service.StaffAuthService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

/** send-otp, refresh and logout are shared with the customer app. */
@RestController
@RequestMapping("/api/v1/auth")
public class StaffAuthController {

	private final StaffAuthService auth;

	public StaffAuthController(StaffAuthService auth) {
		this.auth = auth;
	}

	@PostMapping("/worker/check-phone")
	public ApiResponse<Map<String, Boolean>> checkPhone(@Valid @RequestBody CheckPhoneRequest req,
			HttpServletRequest http) {
		return ApiResponse.ok(Map.of("registered", auth.expertRegistered(req.phone(), http.getRemoteAddr())));
	}

	@PostMapping("/worker/verify-otp")
	public ApiResponse<AuthResponse> worker(@Valid @RequestBody OtpCodeRequest req, HttpServletRequest http) {
		return ApiResponse.ok(auth.verifyExpert(req, http.getRemoteAddr()));
	}

	@PostMapping("/admin/verify-otp")
	public ApiResponse<AuthResponse> admin(@Valid @RequestBody OtpCodeRequest req, HttpServletRequest http) {
		return ApiResponse.ok(auth.verifyAdmin(req, http.getRemoteAddr()));
	}
}
