package com.helper_backend.modules.admin.controller;

import java.io.IOException;
import java.time.Duration;
import java.util.UUID;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

import com.helper_backend.common.exception.ApiException;
import com.helper_backend.modules.admin.service.AdminAuthService;
import com.helper_backend.modules.auth.service.RateLimiter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * For /api/v1/admin: ends idle sessions, limits each role to its own area (see AdminPermissions) and
 * slows down a runaway client. Runs after Spring Security. The path is decoded first, as the routing
 * does, so another spelling of an address meets the same checks.
 */
@Component
public class AdminPermissionFilter extends OncePerRequestFilter {

	/** The signed-in administrator's role, for controllers that decide something finer than the path. */
	public static final String ROLE = "adminRole";

	private static final String PREFIX = "/api/v1/admin/";

	private final ObjectProvider<AdminAuthService> auth;
	private final ObjectProvider<RateLimiter> limiter;

	@Value("${admin.phone-login:false}")
	private boolean phoneLogin;
	@Value("${admin.rate.requests-per-minute:600}")
	private int requestsPerMinute;
	@Value("${admin.rate.changes-per-minute:120}")
	private int changesPerMinute;
	@Value("${admin.rate.exports-per-minute:10}")
	private int exportsPerMinute;

	public AdminPermissionFilter(ObjectProvider<AdminAuthService> auth, ObjectProvider<RateLimiter> limiter) {
		this.auth = auth;
		this.limiter = limiter;
	}

	private static String path(HttpServletRequest request) {
		return UrlPathHelper.defaultInstance.getPathWithinApplication(request);
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		return !path(request).startsWith(PREFIX);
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
				request.setAttribute(ROLE, "SUPER_ADMIN"); // development sign-in only; refused in production
			} else {
				String subject = token.getToken().getSubject();
				String role = auth.getObject().touch(UUID.fromString(session), UUID.fromString(subject));
				if (role == null) {
					refuse(response, 401, "UNAUTHORIZED", "Your session has ended. Please sign in again.");
					return;
				}
				String rest = path(request).substring(PREFIX.length());
				if (!AdminPermissions.allowed(role, request.getMethod(), rest)) {
					refuse(response, 403, "FORBIDDEN", "Your role does not include this");
					return;
				}
				try {
					limit(subject, request, rest);
				} catch (ApiException e) {
					refuse(response, 429, "RATE_LIMITED", "Too many requests. Please try again later.");
					return;
				}
				request.setAttribute(ROLE, role);
			}
		}
		chain.doFilter(request, response);
	}

	private void limit(String admin, HttpServletRequest request, String rest) {
		Duration minute = Duration.ofMinutes(1);
		RateLimiter limits = limiter.getObject();
		limits.hit("admin-api", admin, requestsPerMinute, minute);
		if (request.getParameter("format") != null && !"json".equals(request.getParameter("format"))
				|| rest.endsWith("/export")) {
			limits.hit("admin-export", admin, exportsPerMinute, minute);
		} else if (!"GET".equals(request.getMethod())) {
			limits.hit("admin-change", admin, changesPerMinute, minute);
		}
	}

	private static void refuse(HttpServletResponse response, int status, String code, String message)
			throws IOException {
		response.setStatus(status);
		response.setContentType(MediaType.APPLICATION_JSON_VALUE);
		response.getWriter().write("{\"success\":false,\"error\":{\"code\":\"" + code + "\",\"message\":\"" + message
				+ "\"}}");
	}
}
