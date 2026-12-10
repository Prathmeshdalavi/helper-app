package com.helper_backend.modules.admin.controller;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.helper_backend.common.api.ApiResponse;
import com.helper_backend.common.idempotency.Idempotency;
import com.helper_backend.common.security.CurrentUser;
import com.helper_backend.common.storage.FileStore;
import com.helper_backend.modules.admin.dto.AdminRequests;
import com.helper_backend.modules.admin.service.AdminService;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/admin")
public class AdminController {

	private final AdminService admin;
	private final Idempotency idempotency;

	public AdminController(AdminService admin, Idempotency idempotency) {
		this.admin = admin;
		this.idempotency = idempotency;
	}

	/** Money requests need a key, so a repeated click or retry cannot pay or credit twice. */
	@SuppressWarnings("unchecked")
	private Map<String, Object> once(UUID caller, String scope, String key, Object request,
			Supplier<Map<String, ?>> work) {
		return (Map<String, Object>) idempotency.run(caller, scope, key, request, work);
	}

	@GetMapping("/experts")
	public ApiResponse<List<Map<String, Object>>> experts(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(admin.expertList(CurrentUser.id(jwt)));
	}

	@PutMapping("/experts/{id}/status")
	public ApiResponse<Void> expertStatus(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody AdminRequests.ExpertStatusChange req) {
		admin.expertStatus(CurrentUser.id(jwt), id, req.status());
		return ApiResponse.ok(null);
	}

	@PutMapping("/users/{id}/status")
	public ApiResponse<Void> userStatus(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody AdminRequests.UserStatusChange req) {
		admin.userStatus(CurrentUser.id(jwt), id, req.status());
		return ApiResponse.ok(null);
	}

	@GetMapping("/kyc")
	public ApiResponse<List<Map<String, Object>>> kyc(@AuthenticationPrincipal Jwt jwt,
			@RequestParam(defaultValue = "inReview") String status) {
		return ApiResponse.ok(admin.kycQueue(CurrentUser.id(jwt), status));
	}

	@GetMapping("/kyc/{expertId}/{type}/file")
	public ResponseEntity<byte[]> kycFile(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID expertId,
			@PathVariable String type) {
		return image(admin.kycFile(CurrentUser.id(jwt), expertId, type));
	}

	@PutMapping("/kyc/{expertId}/{type}")
	public ApiResponse<Void> decide(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID expertId,
			@PathVariable String type, @Valid @RequestBody AdminRequests.KycDecision req) {
		admin.decideKyc(CurrentUser.id(jwt), expertId, type, req);
		return ApiResponse.ok(null);
	}

	@GetMapping("/bookings")
	public ApiResponse<List<Map<String, Object>>> bookings(@AuthenticationPrincipal Jwt jwt,
			@RequestParam(required = false) String status) {
		return ApiResponse.ok(admin.bookingList(CurrentUser.id(jwt), status));
	}

	@GetMapping("/bookings/{id}")
	public ApiResponse<Map<String, Object>> booking(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		return ApiResponse.ok(admin.booking(CurrentUser.id(jwt), id));
	}

	@PostMapping("/bookings/{id}/cancel")
	public ApiResponse<Map<String, Object>> cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody AdminRequests.CancelBooking req) {
		return ApiResponse.ok(admin.cancelBooking(CurrentUser.id(jwt), id, req.reason()));
	}

	@GetMapping("/bookings/{id}/photos/before")
	public ResponseEntity<byte[]> before(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		return image(admin.jobPhoto(CurrentUser.id(jwt), id, true));
	}

	@GetMapping("/bookings/{id}/photos/after")
	public ResponseEntity<byte[]> after(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		return image(admin.jobPhoto(CurrentUser.id(jwt), id, false));
	}

	@GetMapping("/leaves")
	public ApiResponse<List<Map<String, Object>>> leaves(@AuthenticationPrincipal Jwt jwt,
			@RequestParam(defaultValue = "PENDING") String status) {
		return ApiResponse.ok(admin.leaves(CurrentUser.id(jwt), status));
	}

	@PutMapping("/leaves/{id}")
	public ApiResponse<Void> leave(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody AdminRequests.LeaveDecision req) {
		admin.decideLeave(CurrentUser.id(jwt), id, req.approved());
		return ApiResponse.ok(null);
	}

	@PostMapping("/overtime-slots")
	public ApiResponse<Map<String, Object>> overtime(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody AdminRequests.OvertimeSlot req) {
		return ApiResponse.ok(admin.addOvertime(CurrentUser.id(jwt), req));
	}

	@PostMapping("/announcements")
	public ApiResponse<Map<String, Object>> announce(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody AdminRequests.Announcement req) {
		return ApiResponse.ok(admin.announce(CurrentUser.id(jwt), req));
	}

	@PutMapping("/hospitals")
	public ApiResponse<Void> hospital(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody AdminRequests.Hospital req) {
		admin.saveHospital(CurrentUser.id(jwt), req);
		return ApiResponse.ok(null);
	}

	@PutMapping("/experts/{id}/insurance")
	public ApiResponse<Void> insurance(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody AdminRequests.Insurance req) {
		admin.saveInsurance(CurrentUser.id(jwt), id, req);
		return ApiResponse.ok(null);
	}

	@PostMapping("/experts/{id}/earnings")
	public ApiResponse<Void> earning(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody AdminRequests.Earning req,
			@RequestHeader(name = "Idempotency-Key", required = false) String key) {
		UUID caller = CurrentUser.id(jwt);
		admin.guard(caller);
		once(caller, "admin-earning", key, List.of(id, req), () -> {
			admin.addEarning(caller, id, req);
			return Map.of();
		});
		return ApiResponse.ok(null);
	}

	@PostMapping("/experts/{id}/payouts")
	public ApiResponse<Map<String, Object>> payout(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody AdminRequests.Payout req,
			@RequestHeader(name = "Idempotency-Key", required = false) String key) {
		UUID caller = CurrentUser.id(jwt);
		admin.guard(caller);
		return ApiResponse.ok(once(caller, "admin-payout", key, List.of(id, req),
				() -> admin.createPayout(caller, id, req.amount())));
	}

	@GetMapping("/payouts")
	public ApiResponse<List<Map<String, Object>>> payouts(@AuthenticationPrincipal Jwt jwt,
			@RequestParam(defaultValue = "processing") String status) {
		return ApiResponse.ok(admin.payouts(CurrentUser.id(jwt), status));
	}

	@PostMapping("/payouts/{id}/approve")
	public ApiResponse<Void> approvePayout(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		admin.approvePayout(CurrentUser.id(jwt), id);
		return ApiResponse.ok(null);
	}

	@PutMapping("/payouts/{id}")
	public ApiResponse<Void> payoutStatus(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody AdminRequests.PayoutStatus req) {
		admin.payoutStatus(CurrentUser.id(jwt), id, req.status());
		return ApiResponse.ok(null);
	}

	@GetMapping("/support/threads")
	public ApiResponse<List<Map<String, Object>>> threads(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(admin.supportThreads(CurrentUser.id(jwt)));
	}

	@GetMapping("/support/{customerId}/messages")
	public ApiResponse<List<Map<String, Object>>> thread(@AuthenticationPrincipal Jwt jwt,
			@PathVariable UUID customerId) {
		return ApiResponse.ok(admin.supportThread(CurrentUser.id(jwt), customerId));
	}

	@PostMapping("/support/{customerId}/messages")
	public ApiResponse<List<Map<String, Object>>> reply(@AuthenticationPrincipal Jwt jwt,
			@PathVariable UUID customerId, @Valid @RequestBody AdminRequests.Reply req) {
		return ApiResponse.ok(admin.reply(CurrentUser.id(jwt), customerId, req.body()));
	}

	@GetMapping("/safety-events")
	public ApiResponse<List<Map<String, Object>>> safety(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(admin.safetyEvents(CurrentUser.id(jwt)));
	}

	@GetMapping("/safety-events/{id}/emergency-contacts")
	public ResponseEntity<ApiResponse<Map<String, Object>>> safetyContacts(@AuthenticationPrincipal Jwt jwt,
			@PathVariable UUID id) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore())
				.body(ApiResponse.ok(admin.safetyContacts(CurrentUser.id(jwt), id)));
	}

	@PostMapping("/safety-events/{id}/acknowledge")
	public ApiResponse<Void> acknowledge(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		admin.acknowledgeSafety(CurrentUser.id(jwt), id);
		return ApiResponse.ok(null);
	}

	@PostMapping("/safety-events/{id}/escalate")
	public ApiResponse<Void> escalate(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody AdminRequests.Escalation req) {
		admin.escalateSafety(CurrentUser.id(jwt), id, req.note());
		return ApiResponse.ok(null);
	}

	@PostMapping("/safety-events/{id}/resolve")
	public ApiResponse<Void> resolve(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		admin.resolveSafety(CurrentUser.id(jwt), id);
		return ApiResponse.ok(null);
	}

	@GetMapping("/audit-log")
	public ApiResponse<List<Map<String, Object>>> audit(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(admin.auditLog(CurrentUser.id(jwt)));
	}

	/** Private documents: never cached, never rendered as anything but the sniffed image type. */
	private static ResponseEntity<byte[]> image(FileStore.StoredFile file) {
		return ResponseEntity.ok()
				.cacheControl(CacheControl.noStore())
				.header("Content-Disposition", "inline")
				.contentType(MediaType.parseMediaType(file.contentType()))
				.body(file.bytes());
	}
}
