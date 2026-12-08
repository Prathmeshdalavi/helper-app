package com.helper_backend.modules.admin.controller;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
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
import com.helper_backend.modules.configuration.ConfigContext;
import com.helper_backend.modules.configuration.ConfigSnapshot;
import com.helper_backend.modules.configuration.ConfigurationService;
import com.helper_backend.modules.configuration.Setting;
import com.helper_backend.modules.configuration.SettingCatalog;
import com.helper_backend.modules.pricing.PricingPreview;
import com.helper_backend.modules.pricing.PricingService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Business settings and the pricing preview. Values in this API are the stored text forms and money is
 * integer paise. Who may propose or approve which module: AdminPermissions.
 */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminConfigController {

	/** Leave everything empty for the global value. At most one of each pair. */
	public record Scope(@Size(max = 40) String city, UUID zoneId, @Size(max = 60) String category,
			@Size(max = 60) String service, @Size(max = 10) String level, UUID workerId) {

		ConfigurationService.Target target() {
			return new ConfigurationService.Target(blank(city), zoneId, blank(category), blank(service), blank(level),
					workerId);
		}

		private static String blank(String s) {
			return s == null || s.isBlank() ? null : s;
		}
	}

	public record Proposal(@NotBlank @Size(max = 80) String key, Scope scope, @Size(max = 500) String value,
			Instant effectiveFrom, @Size(max = 300) String reason) {

		ConfigurationService.Target target() {
			return scope == null ? ConfigurationService.Target.GLOBAL : scope.target();
		}
	}

	public record Decision(@Size(max = 300) String note, Boolean appsAreReady) {
	}

	public record Reason(@NotBlank @Size(max = 300) String reason) {
	}

	public record Preview(@NotBlank @Size(max = 60) String serviceTitle,
			@NotNull @Pattern(regexp = "INSTANT|SCHEDULE") String kind, @Min(15) @Max(720) int minutes,
			Instant startAt, UUID zoneId, Double latitude, Double longitude,
			@Pattern(regexp = "SEED|BLOOM|SHINE|STAR") String level, UUID workerId,
			@Min(0) @Max(10_000_000) Long discountPaise, @Size(max = 20) Map<String, String> changes) {
	}

	private final ConfigurationService configuration;
	private final SettingCatalog settings;
	private final PricingPreview previews;
	private final PricingService pricing;
	private final AdminService admin;

	public AdminConfigController(ConfigurationService configuration, SettingCatalog settings,
			PricingPreview previews, PricingService pricing, AdminService admin) {
		this.configuration = configuration;
		this.settings = settings;
		this.previews = previews;
		this.pricing = pricing;
		this.admin = admin;
	}

	// ---------------------------------------------------------------- reading

	@GetMapping("/config/settings")
	public ApiResponse<List<Map<String, Object>>> list(@AuthenticationPrincipal Jwt jwt,
			@RequestAttribute(AdminPermissionFilter.ROLE) String role,
			@RequestParam(required = false) String module, @RequestParam(required = false) String q,
			@RequestParam(required = false) String status) {
		caller(jwt);
		ConfigSnapshot now = configuration.current();
		List<Map<String, Object>> out = new ArrayList<>();
		for (Setting<?> s : settings.all()) {
			if ((module == null || s.module().equals(module)) && (q == null || s.key().contains(q))
					&& (status == null || s.status().equals(status))) {
				out.add(describe(s, now, ConfigContext.GLOBAL, role));
			}
		}
		return ApiResponse.ok(out);
	}

	/** One setting's effective value for a place, service and worker, and where it comes from. */
	@GetMapping("/config/settings/{key}")
	public ApiResponse<Map<String, Object>> one(@AuthenticationPrincipal Jwt jwt,
			@RequestAttribute(AdminPermissionFilter.ROLE) String role, @PathVariable String key,
			@RequestParam(required = false) String city, @RequestParam(required = false) UUID zoneId,
			@RequestParam(required = false) String category, @RequestParam(required = false) String service,
			@RequestParam(required = false) String level, @RequestParam(required = false) UUID workerId,
			@RequestParam(required = false) Instant at) {
		caller(jwt);
		ConfigSnapshot values = at == null ? configuration.current() : configuration.at(at);
		return ApiResponse.ok(describe(setting(key), values,
				new ConfigContext(city, zoneId, category, service, level, workerId), role));
	}

	/** Every version of one setting at exactly one scope, newest first. */
	@GetMapping("/config/settings/{key}/history")
	public ApiResponse<List<Map<String, Object>>> history(@AuthenticationPrincipal Jwt jwt, @PathVariable String key,
			Scope scope) {
		caller(jwt);
		setting(key);
		return ApiResponse.ok(configuration.history(key, scope.target()));
	}

	@GetMapping("/config/versions/{id}")
	public ApiResponse<Map<String, Object>> version(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		caller(jwt);
		return ApiResponse.ok(configuration.version(id));
	}

	// ---------------------------------------------------------------- workflow

	@PostMapping("/config/preview")
	public ApiResponse<Map<String, Object>> check(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Proposal p) {
		caller(jwt);
		Map<String, Object> out = new LinkedHashMap<>(
				configuration.check(p.key(), p.target(), p.value(), p.effectiveFrom()));
		Setting<?> s = setting(p.key());
		out.put("needsSecondApprover", s.isSensitive());
		out.put("needsAppsReady", s.appImpact() != null);
		out.put("status", s.status());
		out.put("statusNote", s.statusNote());
		return ApiResponse.ok(out);
	}

	@PostMapping("/config/drafts")
	public ApiResponse<Map<String, Object>> draft(@AuthenticationPrincipal Jwt jwt,
			@RequestAttribute(AdminPermissionFilter.ROLE) String role, @Valid @RequestBody Proposal p) {
		UUID caller = caller(jwt);
		require(AdminPermissions.mayPropose(role, setting(p.key()).module()), "propose");
		UUID id = configuration.draft(caller, p.key(), p.target(), p.value(), p.effectiveFrom(), p.reason());
		return ApiResponse.ok(configuration.version(id));
	}

	@PostMapping("/config/versions/{id}/submit")
	public ApiResponse<Map<String, Object>> submit(@AuthenticationPrincipal Jwt jwt,
			@RequestAttribute(AdminPermissionFilter.ROLE) String role, @PathVariable UUID id) {
		UUID caller = caller(jwt);
		require(AdminPermissions.mayPropose(role, moduleOf(id)), "submit");
		configuration.submit(caller, id);
		return ApiResponse.ok(configuration.version(id));
	}

	@PostMapping("/config/versions/{id}/approve")
	public ApiResponse<Map<String, Object>> approve(@AuthenticationPrincipal Jwt jwt,
			@RequestAttribute(AdminPermissionFilter.ROLE) String role, @PathVariable UUID id,
			@Valid @RequestBody Decision d) {
		UUID caller = caller(jwt);
		require(AdminPermissions.mayApprove(role, moduleOf(id)), "approve");
		configuration.approve(caller, id, d.note(), Boolean.TRUE.equals(d.appsAreReady()));
		return ApiResponse.ok(configuration.version(id));
	}

	@PostMapping("/config/versions/{id}/reject")
	public ApiResponse<Map<String, Object>> reject(@AuthenticationPrincipal Jwt jwt,
			@RequestAttribute(AdminPermissionFilter.ROLE) String role, @PathVariable UUID id,
			@Valid @RequestBody Reason r) {
		UUID caller = caller(jwt);
		require(AdminPermissions.mayApprove(role, moduleOf(id)), "reject");
		configuration.reject(caller, id, r.reason());
		return ApiResponse.ok(configuration.version(id));
	}

	@PostMapping("/config/versions/{id}/withdraw")
	public ApiResponse<Map<String, Object>> withdraw(@AuthenticationPrincipal Jwt jwt,
			@RequestAttribute(AdminPermissionFilter.ROLE) String role, @PathVariable UUID id) {
		UUID caller = caller(jwt);
		require(AdminPermissions.mayPropose(role, moduleOf(id)), "withdraw");
		configuration.withdraw(caller, id);
		return ApiResponse.ok(configuration.version(id));
	}

	/** Creates a draft with the earlier value; it still has to be submitted and approved. */
	@PostMapping("/config/versions/{id}/rollback")
	public ApiResponse<Map<String, Object>> rollback(@AuthenticationPrincipal Jwt jwt,
			@RequestAttribute(AdminPermissionFilter.ROLE) String role, @PathVariable UUID id,
			@Valid @RequestBody Reason r) {
		UUID caller = caller(jwt);
		require(AdminPermissions.mayPropose(role, moduleOf(id)), "roll back");
		return ApiResponse.ok(configuration.version(configuration.rollback(caller, id, r.reason())));
	}

	// ---------------------------------------------------------------- pricing

	@PostMapping("/pricing/preview")
	public ApiResponse<Map<String, Object>> price(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Preview p) {
		caller(jwt);
		return ApiResponse.ok(previews.preview(new PricingPreview.Visit(p.serviceTitle(), "INSTANT".equals(p.kind()),
				p.minutes(), p.startAt(), p.zoneId(), p.latitude(), p.longitude(), p.level(), p.workerId(),
				p.discountPaise() == null ? 0 : p.discountPaise()), p.changes() == null ? Map.of() : p.changes()));
	}

	/** What a booking was priced at and, once completed, what each side got. */
	@GetMapping("/bookings/{id}/money")
	public ApiResponse<Map<String, Object>> money(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		caller(jwt);
		return ApiResponse.ok(pricing.breakdown(id));
	}

	// ---------------------------------------------------------------- helpers

	private Map<String, Object> describe(Setting<?> s, ConfigSnapshot values, ConfigContext where, String role) {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("key", s.key());
		out.put("module", s.module());
		out.put("type", s.type());
		out.put("rule", s.rule());
		out.put("value", SettingCatalog.asText(values.get(s, where)));
		out.put("version", values.versionFor(s, where));
		out.put("shippedValue", SettingCatalog.asText(s.fallback(where)));
		out.put("scopes", s.scopes());
		out.put("needsSecondApprover", s.isSensitive());
		out.put("needsAppsReady", s.appImpact() != null);
		out.put("status", s.status());
		out.put("statusNote", s.statusNote());
		out.put("canPropose", AdminPermissions.mayPropose(role, s.module()));
		out.put("canApprove", AdminPermissions.mayApprove(role, s.module()));
		return out;
	}

	private Setting<?> setting(String key) {
		try {
			return settings.require(key);
		} catch (IllegalArgumentException e) {
			throw new ApiException(ErrorCode.NOT_FOUND, "Setting not found");
		}
	}

	private String moduleOf(UUID version) {
		return setting((String) configuration.version(version).get("key")).module();
	}

	private static void require(boolean allowed, String action) {
		if (!allowed) {
			throw new ApiException(ErrorCode.FORBIDDEN, "Your role cannot " + action + " this setting");
		}
	}

	private UUID caller(Jwt jwt) {
		UUID id = CurrentUser.id(jwt);
		admin.guard(id);
		return id;
	}
}
