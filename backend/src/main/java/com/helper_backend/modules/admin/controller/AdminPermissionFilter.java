package com.helper_backend.modules.admin.controller;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import com.helper_backend.modules.admin.service.AdminAuthService;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * For /api/v1/admin: ends idle sessions and limits each admin role to its own area. Runs after
 * Spring Security. SUPER_ADMIN may do everything; anything not listed is for super admins only.
 */
@Component
public class AdminPermissionFilter extends OncePerRequestFilter {

	private static final String PREFIX = "/api/v1/admin/";

	private static final Map<String, Set<String>> AREAS = Map.ofEntries(
			Map.entry("kyc", Set.of("VERIFICATION")),
			Map.entry("experts", Set.of("OPERATIONS", "VERIFICATION", "FINANCE")),
			Map.entry("users", Set.of("OPERATIONS", "SUPPORT")),
			Map.entry("bookings", Set.of("OPERATIONS", "SUPPORT")),
			Map.entry("leaves", Set.of("OPERATIONS")),
			Map.entry("overtime-slots", Set.of("OPERATIONS")),
			Map.entry("announcements", Set.of("OPERATIONS")),
			Map.entry("hospitals", Set.of("OPERATIONS")),
			Map.entry("zones", Set.of("OPERATIONS")),
			Map.entry("payouts", Set.of("FINANCE")),
			Map.entry("ledger", Set.of("FINANCE")),
			Map.entry("coupons", Set.of("FINANCE", "OPERATIONS")),
			Map.entry("incidents", Set.of("SUPPORT", "OPERATIONS")),
			Map.entry("kyc-reverification", Set.of("VERIFICATION")),
			Map.entry("support", Set.of("SUPPORT")),
			Map.entry("complaints", Set.of("SUPPORT")),
			Map.entry("safety-events", Set.of("SUPPORT", "OPERATIONS")));

	private final ObjectProvider<AdminAuthService> auth;

	@Value("${admin.phone-login:false}")
	private boolean phoneLogin;

	public AdminPermissionFilter(ObjectProvider<AdminAuthService> auth) {
		this.auth = auth;
	}

	static boolean allowed(String role, String path) {
		if ("SUPER_ADMIN".equals(role)) {
			return true;
		}
		String[] parts = path.substring(PREFIX.length()).split("/");
		// Money actions that sit under another area belong to finance only.
		if (parts.length == 3 && parts[0].equals("experts") && (parts[2].equals("payouts") || parts[2].equals("earnings"))) {
			return "FINANCE".equals(role);
		}
		// Onboarding decisions belong to the verification team.
		if (parts.length >= 3 && parts[0].equals("experts")
				&& (parts[2].equals("onboarding") || parts[2].equals("references"))) {
			return "VERIFICATION".equals(role);
		}
		return AREAS.getOrDefault(parts[0], Set.of()).contains(role);
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		return !request.getRequestURI().startsWith(PREFIX);
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken token
				&& token.getToken().getClaimAsStringList("roles").contains("ADMIN")) {
			String session = token.getToken().getClaimAsString("sid");
			if (session == null) {
				if (!phoneLogin) {
					refuse(response, 401, "UNAUTHORIZED", "Sign in with your administrator email");
					return;
				}
			} else {
				String role = auth.getObject().touch(UUID.fromString(session), UUID.fromString(token.getToken().getSubject()));
				if (role == null) {
					refuse(response, 401, "UNAUTHORIZED", "Your session has ended. Please sign in again.");
					return;
				}
				if (!allowed(role, request.getRequestURI())) {
					refuse(response, 403, "FORBIDDEN", "Your role does not include this");
					return;
				}
			}
		}
		chain.doFilter(request, response);
	}

	private static void refuse(HttpServletResponse response, int status, String code, String message)
			throws IOException {
		response.setStatus(status);
		response.setContentType(MediaType.APPLICATION_JSON_VALUE);
		response.getWriter().write("{\"success\":false,\"error\":{\"code\":\"" + code + "\",\"message\":\"" + message
				+ "\"}}");
	}
}
