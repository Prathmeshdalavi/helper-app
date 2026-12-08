package com.helper_backend.modules.configuration;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The configuration in force at one moment. Precedence, most specific first: worker, then worker level;
 * within the same worker scope an individual service beats its category; within the same service scope a
 * zone beats its city; anything beats global; nothing configured means the shipped value. At most one
 * version is in force per setting and scope, so the answer is never ambiguous.
 */
public final class ConfigSnapshot {

	/** An override in force. A null value means "removed": the next level down applies. */
	record Entry(long version, String locationType, String locationRef, String serviceType, String serviceRef,
			String workerType, String workerRef, String value) {

		int rank(ConfigContext c) {
			int location = locationType == null ? 0
					: "ZONE".equals(locationType)
							? c.zone() != null && c.zone().toString().equals(locationRef) ? 2 : -1
							: locationRef.equals(c.city()) ? 1 : -1;
			int service = serviceType == null ? 0
					: "SERVICE".equals(serviceType) ? serviceRef.equals(c.service()) ? 2 : -1
							: serviceRef.equals(c.category()) ? 1 : -1;
			int worker = workerType == null ? 0
					: "WORKER".equals(workerType)
							? c.worker() != null && c.worker().toString().equals(workerRef) ? 2 : -1
							: workerRef.equals(c.level()) ? 1 : -1;
			return location < 0 || service < 0 || worker < 0 ? -1 : worker * 9 + service * 3 + location;
		}
	}

	private final Map<String, List<Entry>> entries;
	private final Set<Long> used = new LinkedHashSet<>();

	ConfigSnapshot(Map<String, List<Entry>> entries) {
		this.entries = entries;
	}

	/** Only the values shipped with the deployment: nothing from the database. */
	public static ConfigSnapshot shipped() {
		return new ConfigSnapshot(Map.of());
	}

	/** This configuration with proposed values on top, for previews. Nothing is saved. */
	public ConfigSnapshot with(Map<String, String> proposed) {
		Map<String, List<Entry>> merged = new java.util.HashMap<>(entries);
		proposed.forEach((key, value) -> merged.put(key,
				List.of(new Entry(0, null, null, null, null, null, null, value))));
		return new ConfigSnapshot(merged);
	}

	/** The version a value comes from, or null when it is the shipped value. */
	public Long versionFor(Setting<?> setting, ConfigContext context) {
		Entry best = best(setting, context);
		return best == null ? null : best.version();
	}

	public <T> T get(Setting<T> setting, ConfigContext context) {
		Entry best = best(setting, context);
		if (best == null) {
			return setting.fallback(context);
		}
		used.add(best.version());
		return setting.parse(best.value());
	}

	public <T> T get(Setting<T> setting) {
		return get(setting, ConfigContext.GLOBAL);
	}

	/** A value set for this one worker, or null: used on top of a booking's frozen terms. */
	public <T> T workerOverride(Setting<T> setting, ConfigContext context, UUID worker) {
		Entry best = best(setting, context.withWorker(worker));
		return best == null || !"WORKER".equals(best.workerType()) ? null : setting.parse(best.value());
	}

	/** Version numbers behind the values read so far. */
	public List<Long> usedVersions() {
		return new ArrayList<>(used.stream().filter(v -> v > 0).toList());
	}

	private Entry best(Setting<?> setting, ConfigContext context) {
		Entry best = null;
		int rank = -1;
		for (Entry e : entries.getOrDefault(setting.key(), List.of())) {
			int r = e.value() == null ? -1 : e.rank(context);
			if (r > rank) {
				best = e;
				rank = r;
			}
		}
		return best;
	}
}
