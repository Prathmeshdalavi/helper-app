package com.helper_backend.modules.configuration;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import java.util.function.Function;

/**
 * One configurable business value: its type and limits, the scopes it may be set at, whether a second
 * person must approve it, whether the application acts on it today and whether the apps must change
 * first. Values are stored as text and always read through the parser, which enforces the limits.
 */
public final class Setting<T> {

	public enum ScopeType {
		CITY, ZONE, CATEGORY, SERVICE, LEVEL, WORKER
	}

	private final String key;
	private final Function<String, T> parser;
	private final Function<ConfigContext, T> fallback;
	private Set<ScopeType> scopes = EnumSet.noneOf(ScopeType.class);
	private boolean sensitive;
	private boolean enforced = true;
	private String appImpact;
	private String type = "text";
	private String rule = "";
	private String limitation;

	Setting(String key, Function<String, T> parser, Function<ConfigContext, T> fallback) {
		this.key = key;
		this.parser = parser;
		this.fallback = fallback;
	}

	Setting<T> scoped(ScopeType... allowed) {
		scopes.addAll(Arrays.asList(allowed));
		return this;
	}

	Setting<T> sensitive() {
		sensitive = true;
		return this;
	}

	/** Recorded and versioned, but no feature reads it yet. */
	Setting<T> storedOnly() {
		enforced = false;
		return this;
	}

	/** The apps show or assume the current value: approving another one needs an explicit confirmation. */
	Setting<T> appImpact(String what) {
		appImpact = what;
		return this;
	}

	/** What the value looks like, for forms and error messages. */
	Setting<T> rule(String newType, String description) {
		type = newType;
		rule = description;
		return this;
	}

	/** Works, but not completely: say what is missing. */
	Setting<T> partial(String missing) {
		limitation = missing;
		return this;
	}

	public String type() {
		return type;
	}

	public String rule() {
		return rule;
	}

	/** FULL: the backend acts on it. PARTIAL: something is still missing. FUTURE: nothing reads it yet. */
	public String status() {
		return !enforced ? "FUTURE" : appImpact != null || limitation != null ? "PARTIAL" : "FULL";
	}

	public String statusNote() {
		return !enforced ? "Stored and versioned; no feature reads it yet" : limitation != null ? limitation : appImpact;
	}

	public String key() {
		return key;
	}

	/** @throws IllegalArgumentException when the text is not a valid value for this setting */
	public T parse(String raw) {
		return parser.apply(raw);
	}

	/** The value shipped with this deployment, used when nothing is configured in the database. */
	public T fallback(ConfigContext context) {
		return fallback.apply(context);
	}

	public Set<ScopeType> scopes() {
		return scopes;
	}

	public boolean isSensitive() {
		return sensitive;
	}

	public boolean isEnforced() {
		return enforced;
	}

	public String appImpact() {
		return appImpact;
	}

	public String module() {
		return key.substring(0, key.indexOf('.'));
	}
}
