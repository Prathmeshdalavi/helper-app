package com.helper_backend.modules.helper.controller;

import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.helper_backend.common.api.ApiResponse;
import com.helper_backend.common.idempotency.Idempotency;
import com.helper_backend.common.security.CurrentUser;
import com.helper_backend.modules.helper.dto.ExpertRequests;
import com.helper_backend.modules.helper.service.EarningsService;
import com.helper_backend.modules.helper.service.ExpertLifeService;
import com.helper_backend.modules.helper.service.ExpertService;
import com.helper_backend.modules.helper.service.JobService;

import jakarta.validation.Valid;

/** Everything the expert app does. The expert is always the token's subject. */
@RestController
@RequestMapping("/api/v1/experts")
public class ExpertController {

	private final ExpertService experts;
	private final JobService jobs;
	private final EarningsService earnings;
	private final ExpertLifeService life;
	private final Idempotency idempotency;

	public ExpertController(ExpertService experts, JobService jobs, EarningsService earnings, ExpertLifeService life,
			Idempotency idempotency) {
		this.experts = experts;
		this.jobs = jobs;
		this.earnings = earnings;
		this.life = life;
		this.idempotency = idempotency;
	}

	// profile and onboarding

	@GetMapping("/me")
	public ApiResponse<Map<String, Object>> me(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(experts.me(CurrentUser.id(jwt)));
	}

	@PutMapping("/me/profile")
	public ApiResponse<Map<String, Object>> profile(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody ExpertRequests.Profile req) {
		return ApiResponse.ok(experts.saveProfile(CurrentUser.id(jwt), req));
	}

	@PutMapping("/me/language")
	public ApiResponse<Map<String, Object>> language(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody ExpertRequests.Language req) {
		return ApiResponse.ok(experts.setLanguage(CurrentUser.id(jwt), req.language()));
	}

	@PostMapping(value = "/me/documents/{type}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public ApiResponse<Map<String, String>> document(@AuthenticationPrincipal Jwt jwt, @PathVariable String type,
			@RequestPart("file") MultipartFile file) {
		return ApiResponse.ok(experts.uploadDocument(CurrentUser.id(jwt), type, file));
	}

	@PutMapping("/me/availability")
	public ApiResponse<Map<String, Object>> availability(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody ExpertRequests.Availability req) {
		return ApiResponse.ok(experts.setOnline(CurrentUser.id(jwt), req.online()));
	}

	@PutMapping("/me/location")
	public ApiResponse<Void> location(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody ExpertRequests.Location req) {
		experts.location(CurrentUser.id(jwt), req);
		return ApiResponse.ok(null);
	}

	// jobs

	@GetMapping("/me/offers/current")
	public ApiResponse<Map<String, Object>> offer(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(jobs.currentOffer(CurrentUser.id(jwt)));
	}

	@PostMapping("/me/offers/{id}/accept")
	public ApiResponse<Map<String, Object>> accept(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		return ApiResponse.ok(jobs.accept(CurrentUser.id(jwt), id));
	}

	@PostMapping("/me/offers/{id}/decline")
	public ApiResponse<Void> decline(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		jobs.decline(CurrentUser.id(jwt), id);
		return ApiResponse.ok(null);
	}

	@GetMapping("/me/jobs/active")
	public ApiResponse<Map<String, Object>> active(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(jobs.activeJob(CurrentUser.id(jwt)));
	}

	@GetMapping("/me/jobs")
	public ApiResponse<List<Map<String, Object>>> history(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(jobs.history(CurrentUser.id(jwt)));
	}

	@GetMapping("/me/jobs/{id}")
	public ApiResponse<Map<String, Object>> job(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		return ApiResponse.ok(jobs.job(CurrentUser.id(jwt), id));
	}

	@PostMapping("/me/jobs/{id}/arrive")
	public ApiResponse<Map<String, Object>> arrive(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		return ApiResponse.ok(jobs.arrive(CurrentUser.id(jwt), id));
	}

	@PostMapping(value = "/me/jobs/{id}/photos/before", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public ApiResponse<Map<String, Object>> before(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@RequestPart("file") MultipartFile file) {
		return ApiResponse.ok(jobs.photo(CurrentUser.id(jwt), id, true, file));
	}

	@PostMapping(value = "/me/jobs/{id}/photos/after", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public ApiResponse<Map<String, Object>> after(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@RequestPart("file") MultipartFile file) {
		return ApiResponse.ok(jobs.photo(CurrentUser.id(jwt), id, false, file));
	}

	@PostMapping("/me/jobs/{id}/start")
	public ApiResponse<Map<String, Object>> start(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody ExpertRequests.StartCode req) {
		return ApiResponse.ok(jobs.start(CurrentUser.id(jwt), id, req.code()));
	}

	@PutMapping("/me/jobs/{id}/tasks")
	public ApiResponse<Map<String, Object>> tasks(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody ExpertRequests.Tasks req) {
		return ApiResponse.ok(jobs.tasks(CurrentUser.id(jwt), id, req.doneTasks()));
	}

	@PostMapping("/me/jobs/{id}/complete")
	public ApiResponse<Map<String, Object>> complete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody(required = false) ExpertRequests.Complete req) {
		return ApiResponse.ok(jobs.complete(CurrentUser.id(jwt), id, req == null ? null : req.checkOutCode()));
	}

	@PostMapping("/me/jobs/{id}/extension")
	public ApiResponse<Map<String, Object>> extension(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody ExpertRequests.ExtensionAnswer req) {
		return ApiResponse.ok(jobs.answerExtension(CurrentUser.id(jwt), id, req.approve()));
	}

	@PostMapping("/me/jobs/{id}/customer-rating")
	public ApiResponse<Void> rateCustomer(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody ExpertRequests.Stars req) {
		jobs.rateCustomer(CurrentUser.id(jwt), id, req.stars());
		return ApiResponse.ok(null);
	}

	@GetMapping("/me/today")
	public ApiResponse<Map<String, Object>> today(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(jobs.today(CurrentUser.id(jwt)));
	}

	// money

	@GetMapping("/me/earnings")
	public ApiResponse<Map<String, Object>> earnings(@AuthenticationPrincipal Jwt jwt,
			@RequestParam(defaultValue = "0") int monthsBack) {
		return ApiResponse.ok(earnings.summary(CurrentUser.id(jwt), monthsBack));
	}

	@GetMapping("/me/payouts")
	public ApiResponse<List<Map<String, Object>>> payouts(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(earnings.payouts(CurrentUser.id(jwt)));
	}

	@PutMapping("/me/payout-account")
	public ApiResponse<Map<String, Object>> account(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody ExpertRequests.PayoutAccount req) {
		return ApiResponse.ok(earnings.linkAccount(CurrentUser.id(jwt), req));
	}

	@PostMapping("/me/payouts/early")
	public ApiResponse<Object> early(@AuthenticationPrincipal Jwt jwt,
			@RequestHeader(value = "Idempotency-Key", required = false) String key,
			@Valid @RequestBody ExpertRequests.EarlyPayout req) {
		UUID id = CurrentUser.id(jwt);
		return ApiResponse.ok(idempotency.run(id, "early-payout", key, req, () -> earnings.earlyPayout(id, req.amount())));
	}

	@GetMapping("/me/rate-card")
	public ApiResponse<Map<String, Object>> rateCard(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(earnings.rateCard(CurrentUser.id(jwt)));
	}

	// shifts and safety

	@GetMapping("/me/shifts")
	public ApiResponse<Map<String, Object>> shifts(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(life.shifts(CurrentUser.id(jwt)));
	}

	@PutMapping("/me/attendance/tomorrow")
	public ApiResponse<Map<String, Object>> attendance(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody ExpertRequests.Attendance req) {
		return ApiResponse.ok(life.markTomorrow(CurrentUser.id(jwt), req.present()));
	}

	@PostMapping("/me/leaves")
	public ApiResponse<Map<String, Object>> leave(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody ExpertRequests.Leave req) {
		return ApiResponse.ok(life.applyLeave(CurrentUser.id(jwt), req));
	}

	@GetMapping("/me/overtime")
	public ApiResponse<List<Map<String, Object>>> overtime(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(life.overtime(CurrentUser.id(jwt)));
	}

	@PutMapping("/me/overtime/{slot}")
	public ApiResponse<List<Map<String, Object>>> takeOvertime(@AuthenticationPrincipal Jwt jwt,
			@PathVariable UUID slot) {
		return ApiResponse.ok(life.takeOvertime(CurrentUser.id(jwt), slot, true));
	}

	@DeleteMapping("/me/overtime/{slot}")
	public ApiResponse<List<Map<String, Object>>> dropOvertime(@AuthenticationPrincipal Jwt jwt,
			@PathVariable UUID slot) {
		return ApiResponse.ok(life.takeOvertime(CurrentUser.id(jwt), slot, false));
	}

	@PostMapping("/me/emergency-logout")
	public ApiResponse<Map<String, Object>> emergency(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody ExpertRequests.Emergency req) {
		return ApiResponse.ok(life.emergencyLogout(CurrentUser.id(jwt), req.reason()));
	}

	@PostMapping("/me/sos")
	public ApiResponse<Map<String, Object>> sos(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody ExpertRequests.Sos req) {
		return ApiResponse.ok(life.sos(CurrentUser.id(jwt), req));
	}

	// rewards, shop, training

	@GetMapping("/me/coins")
	public ApiResponse<Map<String, Object>> coins(@AuthenticationPrincipal Jwt jwt,
			@RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM") YearMonth month) {
		return ApiResponse.ok(life.coins(CurrentUser.id(jwt), month));
	}

	@GetMapping("/me/ratings")
	public ApiResponse<List<Map<String, Object>>> ratings(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(life.ratings(CurrentUser.id(jwt)));
	}

	@GetMapping("/me/shop")
	public ApiResponse<List<Map<String, Object>>> shop(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(life.shop(CurrentUser.id(jwt)));
	}

	@PostMapping("/me/shop/orders")
	public ApiResponse<List<Map<String, Object>>> order(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody ExpertRequests.Order req) {
		return ApiResponse.ok(life.order(CurrentUser.id(jwt), req.itemId()));
	}

	@GetMapping("/me/courses")
	public ApiResponse<List<Map<String, Object>>> courses(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(life.courses(CurrentUser.id(jwt)));
	}

	@PostMapping("/me/courses/{id}/lessons")
	public ApiResponse<List<Map<String, Object>>> lesson(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
		return ApiResponse.ok(life.finishLesson(CurrentUser.id(jwt), id));
	}

	// referrals, benefits, updates

	@GetMapping("/me/referrals")
	public ApiResponse<List<Map<String, Object>>> referrals(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(life.referrals(CurrentUser.id(jwt)));
	}

	@PostMapping("/me/referrals")
	public ApiResponse<List<Map<String, Object>>> refer(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody ExpertRequests.Referral req) {
		return ApiResponse.ok(life.refer(CurrentUser.id(jwt), req));
	}

	@GetMapping("/me/insurance")
	public ApiResponse<Map<String, Object>> insurance(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(life.insurance(CurrentUser.id(jwt)));
	}

	@PutMapping("/me/nominee")
	public ApiResponse<Map<String, Object>> nominee(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody ExpertRequests.Nominee req) {
		return ApiResponse.ok(life.saveNominee(CurrentUser.id(jwt), req));
	}

	@GetMapping("/hospitals")
	public ApiResponse<List<Map<String, Object>>> hospitals(@AuthenticationPrincipal Jwt jwt,
			@RequestParam(required = false) String q) {
		return ApiResponse.ok(life.hospitals(CurrentUser.id(jwt), q));
	}

	@GetMapping("/me/updates")
	public ApiResponse<Map<String, Object>> updates(@AuthenticationPrincipal Jwt jwt) {
		return ApiResponse.ok(life.updates(CurrentUser.id(jwt)));
	}
}
