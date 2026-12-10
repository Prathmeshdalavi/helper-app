package com.helper_backend.modules.configuration;

import java.util.UUID;

/** What a value is being resolved for. Any part may be unknown (null). */
public record ConfigContext(String city, UUID zone, String category, String service, String level, UUID worker) {

	public static final ConfigContext GLOBAL = new ConfigContext(null, null, null, null, null, null);

	public ConfigContext withLevel(String newLevel) {
		return new ConfigContext(city, zone, category, service, newLevel, worker);
	}

	public ConfigContext withWorker(UUID newWorker) {
		return new ConfigContext(city, zone, category, service, level, newWorker);
	}
}
