package com.helper_backend.modules.configuration;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.helper_backend.common.audit.Audit;
import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.exception.ErrorCode;
import com.helper_backend.common.persistence.Db;
import com.helper_backend.modules.helper.domain.ExpertLevel;

/**
 * The only writer of business configuration: draft, submit, approve or reject, and roll back by
 * proposing an earlier value again. PostgreSQL is the source of truth and nothing is cached, so every
 * application instance sees an approved change at once. These are internal methods; the HTTP admin API
 * and its per-role permissions come with the admin management step.
 */
@Service
@Transactional
public class ConfigurationService {

	/** Where a value applies. Use at most one of each pair. */
	public record Target(String city, UUID zone, String category, String service, String level, UUID worker) {

		public static final Target GLOBAL = new Target(null, null, null, null, null, null);

		public static Target city(String city) {
			return new Target(city, null, null, null, null, null);
		}

		public static Target zone(UUID zone) {
			return new Target(null, zone, null, null, null, null);
		}

		public static Target category(String category) {
			return new Target(null, null, category, null, null, null);
		}

		public static Target service(String service) {
			return new Target(null, null, null, service, null, null);
		}

		public static Target level(ExpertLevel level) {
			return new Target(null, null, null, null, level.name(), null);
		}

		public static Target worker(UUID worker) {
			return new Target(null, null, null, null, null, worker);
		}

		String[] columns() {
			return new String[] {
					city != null ? "CITY" : zone != null ? "ZONE" : null, city != null ? city : text(zone),
					category != null ? "CATEGORY" : service != null ? "SERVICE" : null,
					category != null ? category : service,
					level != null ? "LEVEL" : worker != null ? "WORKER" : null, level != null ? level : text(worker) };
		}

		private static String text(UUID id) {
			return id == null ? null : id.toString();
		}
	}

	private static final String SCOPE = "location_type, location_ref, service_type, service_ref, worker_type, worker_ref";
	private static final String SAME_SCOPE = "setting_key = ? AND location_type IS NOT DISTINCT FROM ? "
			+ "AND location_ref IS NOT DISTINCT FROM ? AND service_type IS NOT DISTINCT FROM ? "
			+ "AND service_ref IS NOT DISTINCT FROM ? AND worker_type IS NOT DISTINCT FROM ? "
			+ "AND worker_ref IS NOT DISTINCT FROM ?";

	private final Db db;
	private final Audit audit;
	private final Clock clock;
	private final SettingCatalog catalog;

	public ConfigurationService(Db db, Audit audit, Clock clock, SettingCatalog catalog) {
		this.db = db;
		this.audit = audit;
		this.clock = clock;
		this.catalog = catalog;
	}

	// ---------------------------------------------------------------- reading

	@Transactional(readOnly = true)
	public ConfigSnapshot current() {
		return at(clock.instant());
	}

	/** The configuration that was (or is scheduled to be) in force at a moment. */
	@Transactional(readOnly = true)
	public ConfigSnapshot at(Instant moment) {
		return new ConfigSnapshot(entries(moment));
	}

	private Map<String, List<ConfigSnapshot.Entry>> entries(Instant moment) {
		Map<String, List<ConfigSnapshot.Entry>> out = new HashMap<>();
		for (Db.Row r : db.rows("SELECT DISTINCT ON (setting_key, " + SCOPE + ") * FROM config_versions "
				+ "WHERE status = 'APPROVED' AND effective_from <= ? ORDER BY setting_key, " + SCOPE
				+ ", effective_from DESC, version_no DESC", moment)) {
			out.computeIfAbsent(r.str("setting_key"), k -> new ArrayList<>()).add(entry(r));
		}
		return out;
	}

	private static ConfigSnapshot.Entry entry(Db.Row r) {
		return new ConfigSnapshot.Entry(r.lng("version_no"), r.str("location_type"), r.str("location_ref"),
				r.str("service_type"), r.str("service_ref"), r.str("worker_type"), r.str("worker_ref"),
				r.str("value"));
	}

	/** Every version of one setting at one scope, newest first, with its lifecycle state. */
	@Transactional(readOnly = true)
	public List<Map<String, Object>> history(String key, Target target) {
		return db.json("SELECT id AS \"id\", version_no AS \"version\", state AS \"state\", value AS \"newValue\", "
				+ "previous_value AS \"oldValue\", reason AS \"reason\", created_by AS \"changedBy\", "
				+ "decided_by AS \"approvedBy\", decision_note AS \"note\", effective_from AS \"effectiveFrom\", "
				+ "created_at AS \"createdAt\", submitted_at AS \"submittedAt\", decided_at AS \"decidedAt\", "
				+ "rollback_of AS \"rollbackOf\" FROM config_version_states WHERE " + SAME_SCOPE
				+ " ORDER BY version_no DESC", args(key, target.columns()));
	}

	// ---------------------------------------------------------------- workflow

	/** @param value null removes the override at this scope */
	public UUID draft(UUID admin, String key, Target target, String value, Instant effectiveFrom, String reason) {
		requireAdmin(admin);
		Setting<?> setting = setting(key);
		if (reason == null || reason.isBlank()) {
			throw invalid("reason", "Say why this changes");
		}
		requireScope(setting, target);
		if (value != null) {
			parse(setting, value);
		}
		UUID id = UUID.randomUUID();
		String[] s = target.columns();
		db.update("INSERT INTO config_versions (id, setting_key, " + SCOPE + ", value, status, sensitive, reason, "
				+ "effective_from, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'DRAFT', ?, ?, ?, ?)", id, key, s[0],
				s[1], s[2], s[3], s[4], s[5], value, setting.isSensitive(), reason.trim(), effectiveFrom, admin);
		audit.record(admin, "CONFIG_DRAFTED", "config", id, key);
		return id;
	}

	public void submit(UUID admin, UUID id) {
		requireAdmin(admin);
		Db.Row v = lock(id, "DRAFT");
		lockScope(v);
		if (db.count("SELECT count(*) FROM config_versions WHERE status = 'PENDING_APPROVAL' AND " + SAME_SCOPE,
				scopeOf(v)) > 0) {
			throw new ApiException(ErrorCode.CONFLICT, "Another change to this setting is waiting for approval");
		}
		db.update("UPDATE config_versions SET status = 'PENDING_APPROVAL', submitted_at = ? WHERE id = ?",
				clock.instant(), id);
		audit.record(admin, "CONFIG_SUBMITTED", "config", id, v.str("setting_key"));
	}

	/**
	 * Approval makes the value active at once, or at its future effective time. Nothing is ever
	 * backdated, so what happened before cannot be re-priced.
	 */
	public void approve(UUID admin, UUID id, String note, boolean appsAreReady) {
		requireAdmin(admin);
		// One approval at a time, so two changes that are each valid cannot become invalid together.
		db.rows("SELECT pg_advisory_xact_lock(hashtext('business-configuration'))::text");
		Db.Row v = lock(id, "PENDING_APPROVAL");
		Setting<?> setting = setting(v.str("setting_key"));
		if (v.bool("sensitive") && admin.equals(v.uuid("created_by"))) {
			throw new ApiException(ErrorCode.FORBIDDEN, "A second administrator must approve this change");
		}
		if (v.bool("sensitive") && db.count("SELECT count(*) FROM admin_accounts WHERE user_id = ? "
				+ "AND approvals_blocked_until > ?", admin, clock.instant()) > 0) {
			throw new ApiException(ErrorCode.FORBIDDEN, "A new or reset login cannot approve yet");
		}
		String value = v.str("value");
		if (value != null && setting.appImpact() != null && !appsAreReady
				&& !Objects.equals(parse(setting, value), setting.fallback(ConfigContext.GLOBAL))) {
			throw new ApiException(ErrorCode.INVALID_STATE,
					"Confirm the apps are ready first. " + setting.appImpact());
		}
		Instant now = clock.instant();
		Instant from = v.time("effective_from") == null || v.time("effective_from").isBefore(now) ? now
				: v.time("effective_from");
		requireConsistent(v, from);
		String previous = valueAt(from, scopeOf(v));
		db.update("UPDATE config_versions SET status = 'APPROVED', previous_value = ?, effective_from = ?, "
				+ "decided_by = ?, decided_at = ?, decision_note = ?, frontend_ready_confirmed = ? WHERE id = ?",
				previous, from, admin, now, note, appsAreReady, id);
		audit.record(admin, "CONFIG_APPROVED", "config", id, v.str("setting_key"));
	}

	public void reject(UUID admin, UUID id, String note) {
		requireAdmin(admin);
		Db.Row v = lock(id, "PENDING_APPROVAL");
		db.update("UPDATE config_versions SET status = 'REJECTED', decided_by = ?, decided_at = ?, "
				+ "decision_note = ? WHERE id = ?", admin, clock.instant(), note, id);
		audit.record(admin, "CONFIG_REJECTED", "config", id, v.str("setting_key"));
	}

	public void withdraw(UUID admin, UUID id) {
		requireAdmin(admin);
		if (db.update("UPDATE config_versions SET status = 'WITHDRAWN' WHERE id = ? "
				+ "AND status IN ('DRAFT', 'PENDING_APPROVAL')", id) == 0) {
			throw new ApiException(ErrorCode.INVALID_STATE, "Only an open proposal can be withdrawn");
		}
		audit.record(admin, "CONFIG_WITHDRAWN", "config", id, null);
	}

	/** A rollback is an ordinary new proposal carrying the value from before the given version. */
	public UUID rollback(UUID admin, UUID approvedVersion, String reason) {
		Db.Row v = db.require("Configuration version",
				"SELECT * FROM config_versions WHERE id = ? AND status = 'APPROVED'", approvedVersion);
		// Undoing a change that has not started yet takes effect at the same moment, so it never starts.
		Instant when = v.time("effective_from").isAfter(clock.instant()) ? v.time("effective_from") : null;
		UUID id = draft(admin, v.str("setting_key"), targetOf(v), v.str("previous_value"), when, reason);
		db.update("UPDATE config_versions SET rollback_of = ? WHERE id = ?", approvedVersion, id);
		return id;
	}

	private static Target targetOf(Db.Row v) {
		UUID zone = "ZONE".equals(v.str("location_type")) ? UUID.fromString(v.str("location_ref")) : null;
		UUID worker = "WORKER".equals(v.str("worker_type")) ? UUID.fromString(v.str("worker_ref")) : null;
		return new Target("CITY".equals(v.str("location_type")) ? v.str("location_ref") : null, zone,
				"CATEGORY".equals(v.str("service_type")) ? v.str("service_ref") : null,
				"SERVICE".equals(v.str("service_type")) ? v.str("service_ref") : null,
				"LEVEL".equals(v.str("worker_type")) ? v.str("worker_ref") : null, worker);
	}

	/** One version with its scope, and the value in force for that scope right now. */
	@Transactional(readOnly = true)
	public Map<String, Object> version(UUID id) {
		Db.Row v = db.require("Configuration version", "SELECT * FROM config_version_states WHERE id = ?", id);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("id", id);
		out.put("version", v.lng("version_no"));
		out.put("key", v.str("setting_key"));
		out.put("scope", targetOf(v));
		out.put("state", v.str("state"));
		out.put("newValue", v.str("value"));
		out.put("oldValue", v.str("previous_value"));
		out.put("currentValue", valueAt(clock.instant(), scopeOf(v)));
		out.put("sensitive", v.bool("sensitive"));
		out.put("reason", v.str("reason"));
		out.put("note", v.str("decision_note"));
		out.put("changedBy", v.uuid("created_by"));
		out.put("approvedBy", v.uuid("decided_by"));
		out.put("effectiveFrom", v.time("effective_from"));
		out.put("createdAt", v.time("created_at"));
		out.put("submittedAt", v.time("submitted_at"));
		out.put("decidedAt", v.time("decided_at"));
		out.put("rollbackOf", v.uuid("rollback_of"));
		return out;
	}

	/**
	 * What proposing a value would mean, without saving anything.
	 *
	 * @return the value now in force at that scope, and a conflict message or null
	 */
	@Transactional(readOnly = true)
	public Map<String, Object> check(String key, Target target, String value, Instant effectiveFrom) {
		Setting<?> setting = setting(key);
		requireScope(setting, target);
		if (value != null) {
			parse(setting, value);
		}
		String[] s = target.columns();
		Map<String, Object> candidate = new HashMap<>();
		candidate.put("setting_key", key);
		candidate.put("version_no", Long.MAX_VALUE);
		String[] columns = SCOPE.split(", ");
		for (int i = 0; i < columns.length; i++) {
			candidate.put(columns[i], s[i]);
		}
		candidate.put("value", value);
		Instant now = clock.instant();
		Instant from = effectiveFrom == null || effectiveFrom.isBefore(now) ? now : effectiveFrom;
		String problem = null;
		try {
			requireConsistent(new Db.Row(candidate), from);
		} catch (ApiException e) {
			problem = e.getMessage();
		}
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("key", key);
		out.put("scope", target);
		out.put("currentValue", valueAt(now, args(key, s)));
		out.put("proposedValue", value);
		out.put("effectiveFrom", from);
		out.put("valid", problem == null);
		out.put("problem", problem);
		return out;
	}

	/** Why these values do not agree with each other for this place and service, or null. */
	public String conflict(ConfigSnapshot values, ConfigContext context) {
		return problem(values, context);
	}

	private String valueAt(Instant moment, Object[] scope) {
		return db.find("SELECT value FROM config_versions WHERE status = 'APPROVED' AND effective_from <= ? AND "
				+ SAME_SCOPE + " ORDER BY effective_from DESC, version_no DESC LIMIT 1", prepend(moment, scope))
				.map(r -> r.str("value")).orElse(null);
	}

	// ---------------------------------------------------------------- validation

	/**
	 * Checks that settings still agree with each other once the candidate is applied, at every
	 * combination of scopes in use, now and at every later scheduled change.
	 */
	private void requireConsistent(Db.Row candidate, Instant from) {
		Set<Instant> moments = new LinkedHashSet<>();
		moments.add(from);
		db.rows("SELECT DISTINCT effective_from FROM config_versions WHERE status = 'APPROVED' AND effective_from > ?",
				from).forEach(r -> moments.add(r.time("effective_from")));
		for (Instant moment : moments) {
			Map<String, List<ConfigSnapshot.Entry>> entries = entries(moment);
			String key = candidate.str("setting_key");
			ConfigSnapshot.Entry added = entry(candidate);
			boolean replacedLater = !moment.equals(from) && db.count("SELECT count(*) FROM config_versions "
					+ "WHERE status = 'APPROVED' AND effective_from > ? AND effective_from <= ? AND " + SAME_SCOPE,
					prepend(from, prepend(moment, scopeOf(candidate)))) > 0;
			if (!replacedLater) {
				List<ConfigSnapshot.Entry> list = new ArrayList<>(entries.getOrDefault(key, List.of()));
				list.removeIf(e -> sameScope(e, added));
				list.add(added);
				entries.put(key, list);
			}
			ConfigSnapshot snapshot = new ConfigSnapshot(entries);
			for (ConfigContext context : contexts(entries)) {
				String problem = problem(snapshot, context);
				if (problem != null) {
					throw new ApiException(ErrorCode.CONFLICT, problem);
				}
			}
		}
	}

	private String problem(ConfigSnapshot s, ConfigContext c) {
		if (s.get(catalog.minMinutes, c) > s.get(catalog.maxMinutes, c)) {
			return "The shortest visit cannot be longer than the longest";
		}
		if (s.get(catalog.firstSlotMinute, c) > s.get(catalog.lastSlotMinute, c)) {
			return "The first slot cannot be after the last";
		}
		if (s.get(catalog.opensAtHour, c) >= s.get(catalog.closesAtHour, c)) {
			return "Opening time must be before closing time";
		}
		if (s.get(catalog.tipMinPaise, c) > s.get(catalog.tipMaxPaise, c)) {
			return "The smallest tip cannot exceed the largest";
		}
		if (s.get(catalog.initialRadiusKm, c) > s.get(catalog.expandedRadiusKm, c)) {
			return "The first search radius cannot exceed the wider one";
		}
		if (s.get(catalog.priceModel, c) == SettingCatalog.PriceModel.HOURLY && s.get(catalog.hourlyPaise, c) == 0) {
			return "Hourly pricing needs pricing.hourly-paise at the same scope or wider";
		}
		SettingCatalog.PayModel pay = s.get(catalog.payModel, c);
		if (pay == SettingCatalog.PayModel.PLATFORM_FIXED && s.get(catalog.platformFixedPaise, c) == 0) {
			return "A fixed commission needs pay.platform-fixed-paise";
		}
		if (pay == SettingCatalog.PayModel.WORKER_HOURLY && s.get(catalog.workerHourlyPaise, c) == 0) {
			return "Hourly worker pay needs pay.worker-hourly-paise";
		}
		if (!s.get(catalog.travelSlabs, c).isEmpty() && (s.get(catalog.travelWorkerShareBp, c) < 0
				|| s.get(catalog.travelReference, c) == SettingCatalog.TravelReference.NONE)) {
			return "Travel charges need a decided reference point and worker share first";
		}
		if (s.get(catalog.cancellationPolicy, c) == com.helper_backend.config.RulesProperties.CancellationPolicy.APPROVED
				&& (s.get(catalog.approvedBeforeAssignmentFeePaise, c) < 0
						|| s.get(catalog.approvedAfterAcceptanceFeePaise, c) < 0)) {
			return "The approved cancellation policy needs its two fees first";
		}
		int below = -1;
		for (ExpertLevel level : ExpertLevel.values()) {
			int needed = s.get(catalog.levelCoinsNeeded, c.withLevel(level.name()));
			if (needed <= below || (level == ExpertLevel.SEED && needed != 0)) {
				return "Levels must start at 0 coins and increase";
			}
			below = needed;
		}
		return null;
	}

	/** One context for every combination of the location, service and worker scopes in use. */
	private List<ConfigContext> contexts(Map<String, List<ConfigSnapshot.Entry>> entries) {
		Set<List<String>> places = new LinkedHashSet<>();
		Set<List<String>> services = new LinkedHashSet<>();
		Set<List<String>> workers = new LinkedHashSet<>();
		places.add(java.util.Arrays.asList(null, null));
		services.add(java.util.Arrays.asList(null, null));
		workers.add(java.util.Arrays.asList(null, null));
		entries.values().forEach(list -> list.forEach(e -> {
			places.add(java.util.Arrays.asList(e.locationType(), e.locationRef()));
			services.add(java.util.Arrays.asList(e.serviceType(), e.serviceRef()));
			workers.add(java.util.Arrays.asList(e.workerType(), e.workerRef()));
		}));
		List<ConfigContext> out = new ArrayList<>();
		for (List<String> p : places) {
			UUID zone = "ZONE".equals(p.get(0)) ? UUID.fromString(p.get(1)) : null;
			String city = "CITY".equals(p.get(0)) ? p.get(1)
					: zone == null ? null
							: db.find("SELECT city FROM service_zones WHERE id = ?", zone).map(r -> r.str("city"))
									.orElse(null);
			for (List<String> s : services) {
				for (List<String> w : workers) {
					out.add(new ConfigContext(city, zone, "CATEGORY".equals(s.get(0)) ? s.get(1) : null,
							"SERVICE".equals(s.get(0)) ? s.get(1) : null, "LEVEL".equals(w.get(0)) ? w.get(1) : null,
							"WORKER".equals(w.get(0)) ? UUID.fromString(w.get(1)) : null));
				}
			}
		}
		return out;
	}

	private void requireScope(Setting<?> setting, Target t) {
		if ((t.city() != null && t.zone() != null) || (t.category() != null && t.service() != null)
				|| (t.level() != null && t.worker() != null)) {
			throw invalid("scope", "Choose one location, one service and one worker scope at most");
		}
		String[] c = t.columns();
		for (String type : new String[] { c[0], c[2], c[4] }) {
			if (type != null && !setting.scopes().contains(Setting.ScopeType.valueOf(type))) {
				throw invalid("scope", setting.key() + " cannot be set per " + type.toLowerCase(java.util.Locale.ROOT));
			}
		}
		requireExists(t.city(), "SELECT count(*) FROM service_zones WHERE city = ?", t.city());
		requireExists(t.zone(), "SELECT count(*) FROM service_zones WHERE id = ?", t.zone());
		requireExists(t.category(), "SELECT count(*) FROM service_categories WHERE title = ?", t.category());
		if (t.service() != null && !"Home help".equals(t.service())) {
			requireExists(t.service(), "SELECT count(*) FROM (SELECT title FROM service_categories UNION ALL "
					+ "SELECT title FROM extra_services) s WHERE title = ?", t.service());
		}
		if (t.level() != null && java.util.Arrays.stream(ExpertLevel.values()).noneMatch(l -> l.name().equals(t.level()))) {
			throw invalid("scope", "Unknown level");
		}
		requireExists(t.worker(), "SELECT count(*) FROM experts WHERE user_id = ?", t.worker());
	}

	private void requireExists(Object ref, String sql, Object arg) {
		if (ref != null && db.count(sql, arg) == 0) {
			throw invalid("scope", "Unknown " + ref);
		}
	}

	private Object parse(Setting<?> setting, String value) {
		try {
			return setting.parse(value);
		} catch (RuntimeException e) {
			throw invalid("value", e.getMessage() == null ? "Not a valid value" : e.getMessage());
		}
	}

	private Setting<?> setting(String key) {
		try {
			return catalog.require(key);
		} catch (IllegalArgumentException e) {
			throw invalid("key", e.getMessage());
		}
	}

	private void requireAdmin(UUID admin) {
		if (db.count("SELECT count(*) FROM users WHERE id = ? AND role = 'ADMIN' AND status = 'ACTIVE'", admin) == 0) {
			throw new ApiException(ErrorCode.FORBIDDEN, "Administrators only");
		}
	}

	private Db.Row lock(UUID id, String status) {
		Db.Row v = db.require("Configuration version", "SELECT * FROM config_versions WHERE id = ? FOR UPDATE", id);
		if (!status.equals(v.str("status"))) {
			throw new ApiException(ErrorCode.INVALID_STATE, "This version is " + v.str("status"));
		}
		return v;
	}

	private void lockScope(Db.Row v) {
		db.rows("SELECT pg_advisory_xact_lock(hashtext(?))::text", java.util.Arrays.toString(scopeOf(v)));
	}

	private static Object[] scopeOf(Db.Row v) {
		return new Object[] { v.str("setting_key"), v.str("location_type"), v.str("location_ref"),
				v.str("service_type"), v.str("service_ref"), v.str("worker_type"), v.str("worker_ref") };
	}

	private static Object[] args(String key, String[] s) {
		return new Object[] { key, s[0], s[1], s[2], s[3], s[4], s[5] };
	}

	private static Object[] prepend(Object first, Object[] rest) {
		Object[] out = new Object[rest.length + 1];
		out[0] = first;
		System.arraycopy(rest, 0, out, 1, rest.length);
		return out;
	}

	private static boolean sameScope(ConfigSnapshot.Entry a, ConfigSnapshot.Entry b) {
		return Objects.equals(a.locationType(), b.locationType()) && Objects.equals(a.locationRef(), b.locationRef())
				&& Objects.equals(a.serviceType(), b.serviceType()) && Objects.equals(a.serviceRef(), b.serviceRef())
				&& Objects.equals(a.workerType(), b.workerType()) && Objects.equals(a.workerRef(), b.workerRef());
	}

	private static ApiException invalid(String field, String message) {
		Map<String, String> fields = new LinkedHashMap<>();
		fields.put(field, message);
		return new ApiException(ErrorCode.VALIDATION_FAILED, message, fields);
	}
}
