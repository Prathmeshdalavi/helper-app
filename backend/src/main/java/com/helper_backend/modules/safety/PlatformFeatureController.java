package com.helper_backend.modules.safety;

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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.helper_backend.common.api.ApiResponse;
import com.helper_backend.common.security.CurrentUser;
import com.helper_backend.common.util.PhoneNumbers;
import com.helper_backend.modules.chat.ChatService;
import com.helper_backend.modules.chat.ChatSocket;
import com.helper_backend.modules.notification.NotificationService;
import com.helper_backend.modules.zone.ZoneService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Notifications, safety, chat and serviceability for any signed-in user. Every action is on the caller's own data or a booking the caller is part of.
 */
@RestController
@RequestMapping("/api/v1")
public class PlatformFeatureController {

	public record Contact(@NotBlank @Size(min = 2, max = 60) String name,
			@NotBlank @Pattern(regexp = PhoneNumbers.NATIONAL_REGEX) String phone,
			@NotBlank @Size(max = 30) String relation) {
	}

	public record Complaint(@NotBlank @Pattern(regexp = "SERVICE|SAFETY|PAYMENT|BEHAVIOUR|OTHER") String category,
			@NotBlank @Size(max = 1000) String description) {
	}

	public record Block(@Size(max = 200) String reason) {
	}

	public record Consent(@NotBlank @Size(max = 30) String document, @NotBlank @Size(max = 20) String version) {
	}

	public record Device(@NotBlank @Size(max = 300) String token,
			@NotBlank @Pattern(regexp = "ANDROID|IOS|WEB") String platform) {
	}

	public record Message(@NotBlank @Size(max = 1000) String body) {
	}

	public record Place(@DecimalMin("-90") @DecimalMax("90") double latitude,
			@DecimalMin("-180") @DecimalMax("180") double longitude) {
	}

	private final SafetyService safety;
	private final NotificationService notifications;
	private final ChatService chat;
	private final ChatSocket socket;
	private final ZoneService zones;

	public PlatformFeatureController(SafetyService safety, NotificationService notifications, ChatService chat,
			ChatSocket socket, ZoneService zones) {
		this.safety = safety;
		this.notifications = notifications;
		this.chat = chat;
		this.socket = socket;
		this.zones = zones;
	}

	@GetMapping("/notifications")
	public ApiResponse<List<Map<String, Object>>> notifications(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(notifications.history(CurrentUser.id(jwt)));
	}

	@PostMapping("/notifications/read")
	public ApiResponse<Void> read(@AuthenticationPrincipal Jwt jwt) {
		notifications.markAllRead(CurrentUser.id(jwt));
		return ApiResponse.ok(null);
	}

	@PutMapping("/notifications/devices")
	public ApiResponse<Void> device(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Device req) {
		notifications.registerDevice(CurrentUser.id(jwt), req.token(), req.platform());
		return ApiResponse.ok(null);
	}

	@DeleteMapping("/notifications/devices")
	public ApiResponse<Void> forget(@AuthenticationPrincipal Jwt jwt, @RequestParam String token) {
		notifications.removeDevice(CurrentUser.id(jwt), token);
		return ApiResponse.ok(null);
	}

	@GetMapping("/safety/contacts")
	public ApiResponse<List<Map<String, Object>>> contacts(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(safety.contacts(CurrentUser.id(jwt)));
	}

	@PostMapping("/safety/contacts")
	public ApiResponse<List<Map<String, Object>>> addContact(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody Contact req) {
		return ApiResponse.ok(safety.addContact(CurrentUser.id(jwt), req.name(), req.phone(), req.relation()));
	}

	@DeleteMapping("/safety/contacts/{id}")
	public ApiResponse<Void> removeContact(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		safety.removeContact(CurrentUser.id(jwt), id);
		return ApiResponse.ok(null);
	}

	@PostMapping("/safety/bookings/{id}/block")
	public ApiResponse<Void> block(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody Block req) {
		safety.block(CurrentUser.id(jwt), id, req.reason());
		return ApiResponse.ok(null);
	}

	@GetMapping("/safety/blocks")
	public ApiResponse<List<Map<String, Object>>> blocks(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(safety.blocks(CurrentUser.id(jwt)));
	}

	@DeleteMapping("/safety/blocks/{userId}")
	public ApiResponse<Void> unblock(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID userId) {
		safety.unblock(CurrentUser.id(jwt), userId);
		return ApiResponse.ok(null);
	}

	@GetMapping("/safety/consents")
	public ApiResponse<List<Map<String, Object>>> consents(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(safety.consents(CurrentUser.id(jwt)));
	}

	@PostMapping("/safety/bookings/{id}/complaints")
	public ApiResponse<Map<String, Object>> complain(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody Complaint req) {
		return ApiResponse.ok(safety.complain(CurrentUser.id(jwt), id, req.category(), req.description()));
	}

	@PostMapping("/safety/bookings/{id}/call")
	public ApiResponse<Map<String, Object>> call(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		return ApiResponse.ok(safety.call(CurrentUser.id(jwt), id));
	}

	@PostMapping("/safety/consents")
	public ApiResponse<Void> consent(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Consent req) {
		safety.consent(CurrentUser.id(jwt), req.document(), req.version());
		return ApiResponse.ok(null);
	}

	@GetMapping("/chat/{bookingId}/messages")
	public ApiResponse<List<Map<String, Object>>> history(@AuthenticationPrincipal Jwt jwt,
			@PathVariable UUID bookingId) {
		return ApiResponse.ok(chat.history(CurrentUser.id(jwt), bookingId));
	}

	@PostMapping("/chat/{bookingId}/messages")
	public ApiResponse<Map<String, Object>> send(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID bookingId,
			@Valid @RequestBody Message req) {
		Map<String, Object> sent = chat.send(CurrentUser.id(jwt), bookingId, req.body());
		socket.publish(bookingId, sent);
		return ApiResponse.ok(sent);
	}

	@GetMapping("/zones/check")
	public ApiResponse<Map<String, Object>> check(@RequestParam double latitude, @RequestParam double longitude) {
		return ApiResponse.ok(Map.of("serviceable", zones.serviceable(latitude, longitude)));
	}

	@PostMapping("/zones/waitlist")
	public ApiResponse<Void> waitlist(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Place req) {
		zones.joinWaitlist(CurrentUser.id(jwt), req.latitude(), req.longitude());
		return ApiResponse.ok(null);
	}
}
