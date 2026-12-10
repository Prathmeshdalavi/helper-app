package com.helper_backend.modules.address.controller;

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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.helper_backend.common.api.ApiResponse;
import com.helper_backend.common.security.CurrentUser;
import com.helper_backend.modules.address.dto.AddressRequest;
import com.helper_backend.modules.address.service.AddressService;

import jakarta.validation.Valid;

/** Every response is the full list, which is what the saved-addresses sheet renders. */
@RestController
@RequestMapping("/api/v1/users/me/addresses")
public class AddressController {

	private final AddressService addresses;

	public AddressController(AddressService addresses) {
		this.addresses = addresses;
	}

	@GetMapping
	public ApiResponse<List<Map<String, Object>>> list(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(addresses.list(CurrentUser.id(jwt)));
	}

	@PostMapping
	public ApiResponse<List<Map<String, Object>>> add(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody AddressRequest req) {
		return ApiResponse.ok(addresses.add(CurrentUser.id(jwt), req));
	}

	@PutMapping("/{id}")
	public ApiResponse<List<Map<String, Object>>> update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody AddressRequest req) {
		return ApiResponse.ok(addresses.update(CurrentUser.id(jwt), id, req));
	}

	@PutMapping("/{id}/select")
	public ApiResponse<List<Map<String, Object>>> select(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		return ApiResponse.ok(addresses.select(CurrentUser.id(jwt), id));
	}

	@DeleteMapping("/{id}")
	public ApiResponse<List<Map<String, Object>>> remove(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		return ApiResponse.ok(addresses.remove(CurrentUser.id(jwt), id));
	}
}
