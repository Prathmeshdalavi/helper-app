package com.helper_backend.modules.configuration;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.helper_backend.common.api.ApiResponse;

/**
 * What an app may read before sign-in: versions, legal document versions, the support emergency contact
 * and feature flags. Everything here is public, so only settings meant to be public are listed.
 */
@RestController
@RequestMapping("/api/v1/app")
public class AppConfigController {

	private final ConfigurationService configuration;
	private final SettingCatalog settings;

	public AppConfigController(ConfigurationService configuration, SettingCatalog settings) {
		this.configuration = configuration;
		this.settings = settings;
	}

	@GetMapping("/config")
	public ApiResponse<Map<String, Object>> config() {
		ConfigSnapshot config = configuration.current();
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("minCustomerVersion", config.get(settings.minCustomerVersion));
		out.put("minWorkerVersion", config.get(settings.minWorkerVersion));
		out.put("updateMandatory", config.get(settings.updateMandatory));
		out.put("termsVersion", config.get(settings.termsVersion));
		out.put("privacyVersion", config.get(settings.privacyVersion));
		out.put("emergencyContact", config.get(settings.emergencyContact));
		out.put("featureFlags", config.get(settings.featureFlags));
		return ApiResponse.ok(out);
	}
}
