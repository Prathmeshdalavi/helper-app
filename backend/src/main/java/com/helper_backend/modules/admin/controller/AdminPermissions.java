package com.helper_backend.modules.admin.controller;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The one table of what each administrator role may do. A permission is "area:read" or "area:write".
 * SUPER_ADMIN may do everything; a path that is not listed is for super admins only. Business settings
 * have their own rule per module: who may propose, and who may approve.
 */
public final class AdminPermissions {

	public static final List<String> ROLES = List.of("SUPER_ADMIN", "OPERATIONS", "FINANCE", "VERIFICATION", "SUPPORT",
			"MARKETING", "AUDITOR");

	private record Area(Set<String> write, Set<String> read) {
	}

	private static final Map<String, Area> AREAS = new LinkedHashMap<>();

	private static void area(String name, Set<String> write, String... alsoRead) {
		AREAS.put(name, new Area(write, Set.of(alsoRead)));
	}

	static {
		area("users", Set.of("OPERATIONS", "SUPPORT"), "AUDITOR");
		area("experts", Set.of("OPERATIONS", "VERIFICATION", "FINANCE"), "AUDITOR");
		area("verification", Set.of("VERIFICATION"));
		area("bookings", Set.of("OPERATIONS", "SUPPORT"), "FINANCE", "AUDITOR");
		area("operations", Set.of("OPERATIONS"), "AUDITOR");
		area("announcements", Set.of("OPERATIONS", "MARKETING"), "AUDITOR");
		area("zones", Set.of("OPERATIONS"), "FINANCE", "MARKETING", "AUDITOR");
		area("finance", Set.of("FINANCE"), "AUDITOR");
		area("coupons", Set.of("FINANCE", "OPERATIONS", "MARKETING"), "AUDITOR");
		area("safety", Set.of("SUPPORT", "OPERATIONS"));
		area("support", Set.of("SUPPORT"));
		area("audit", Set.of(), "AUDITOR");
		area("accounts", Set.of(), "AUDITOR");
		area("config", Set.of("OPERATIONS", "FINANCE", "VERIFICATION", "SUPPORT", "MARKETING"), "AUDITOR");
		area("reports", Set.of("FINANCE"), "AUDITOR");
		area("pricing", Set.of("FINANCE", "OPERATIONS", "MARKETING"), "AUDITOR");
		area("dashboard", Set.of("OPERATIONS", "FINANCE", "VERIFICATION", "SUPPORT", "MARKETING"), "AUDITOR");
	}

	/** First path segment after /api/v1/admin/ to area. */
	private static final Map<String, String> SEGMENTS = Map.ofEntries(Map.entry("users", "users"),
			Map.entry("experts", "experts"), Map.entry("kyc", "verification"),
			Map.entry("kyc-reverification", "verification"), Map.entry("bookings", "bookings"),
			Map.entry("leaves", "operations"), Map.entry("overtime-slots", "operations"),
			Map.entry("hospitals", "operations"), Map.entry("announcements", "announcements"),
			Map.entry("zones", "zones"), Map.entry("payouts", "finance"), Map.entry("ledger", "finance"),
			Map.entry("coupons", "coupons"), Map.entry("incidents", "safety"), Map.entry("safety-events", "safety"),
			Map.entry("support", "support"), Map.entry("complaints", "support"), Map.entry("audit-log", "audit"),
			Map.entry("accounts", "accounts"), Map.entry("config", "config"), Map.entry("reports", "reports"),
			Map.entry("pricing", "pricing"), Map.entry("dashboard", "dashboard"));

	/** Modules whose sensitive changes move money: only finance (or a super admin) may approve them. */
	private static final Set<String> MONEY_MODULES = Set.of("pricing", "pay", "offers", "cancellation", "tips",
			"payments", "payout");

	private static final Map<String, Set<String>> PROPOSES = Map.of(
			"FINANCE", MONEY_MODULES,
			"OPERATIONS", Set.of("booking", "allocation", "zones", "visit", "safety", "cancellation", "app",
					"notifications"),
			"VERIFICATION", Set.of("worker"),
			"SUPPORT", Set.of("safety"),
			"MARKETING", Set.of("offers", "notifications"));

	private AdminPermissions() {
	}

	public static boolean mayPropose(String role, String module) {
		return "SUPER_ADMIN".equals(role) || PROPOSES.getOrDefault(role, Set.of()).contains(module);
	}

	public static boolean mayApprove(String role, String module) {
		if (MONEY_MODULES.contains(module)) {
			return "SUPER_ADMIN".equals(role) || "FINANCE".equals(role);
		}
		return mayPropose(role, module);
	}

	public static boolean has(String role, String area, boolean write) {
		if ("SUPER_ADMIN".equals(role)) {
			return true;
		}
		Area a = AREAS.get(area);
		return a != null && (a.write().contains(role) || (!write && a.read().contains(role)));
	}

	public static Set<String> of(String role) {
		Set<String> out = new TreeSet<>();
		AREAS.keySet().forEach(area -> {
			if (has(role, area, false)) {
				out.add(area + ":read");
			}
			if (has(role, area, true)) {
				out.add(area + ":write");
			}
		});
		return out;
	}

	/** @param path the decoded path after /api/v1/admin/ */
	static boolean allowed(String role, String method, String path) {
		if ("SUPER_ADMIN".equals(role)) {
			return true;
		}
		String[] parts = path.split("/");
		// Everyone may see and secure their own account; records check the permission of what is asked for.
		if (parts[0].equals("me") || parts[0].equals("records")) {
			return ROLES.contains(role);
		}
		boolean read = "GET".equals(method) || "HEAD".equals(method)
				// Previews calculate and change nothing.
				|| path.equals("pricing/preview") || path.equals("config/preview");
		String area = SEGMENTS.get(parts[0]);
		if (parts.length >= 3 && parts[0].equals("experts")) {
			// Money and onboarding decisions that sit under an expert belong to their own teams.
			if (parts[2].equals("payouts") || parts[2].equals("earnings")) {
				area = "finance";
			} else if (parts[2].equals("onboarding") || parts[2].equals("references")) {
				area = "verification";
			}
		}
		// Auditors never open private documents or photographs.
		if ("AUDITOR".equals(role) && (path.endsWith("/file") || path.contains("/photo"))) {
			return false;
		}
		return area != null && has(role, area, !read);
	}
}
