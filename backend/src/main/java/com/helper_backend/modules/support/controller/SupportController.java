package com.helper_backend.modules.support.controller;

import java.util.List;
import java.util.Map;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.helper_backend.common.api.ApiResponse;
import com.helper_backend.common.security.CurrentUser;
import com.helper_backend.modules.support.service.SupportService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@RestController
@RequestMapping("/api/v1/support/messages")
public class SupportController {

	public record MessageRequest(@NotBlank(message = "Enter a message") @Size(max = 1000) String body) {
	}

	private final SupportService support;

	public SupportController(SupportService support) {
		this.support = support;
	}

	@GetMapping
	public ApiResponse<List<Map<String, Object>>> list(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(support.thread(CurrentUser.id(jwt)));
	}

	@PostMapping
	public ApiResponse<List<Map<String, Object>>> send(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody MessageRequest req) {
		return ApiResponse.ok(support.send(CurrentUser.id(jwt), req.body().trim()));
	}
}
