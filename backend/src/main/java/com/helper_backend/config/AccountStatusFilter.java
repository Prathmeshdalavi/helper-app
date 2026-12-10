package com.helper_backend.config;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import com.helper_backend.common.security.AccountAccess;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Runs after Spring Security and stops a still-valid access token once its account is closed.
 * Closed accounts get 401, so the apps try to refresh, fail and sign out. A suspended expert gets the
 * same 403 as before. The sign-in endpoints do their own checks.
 */
@Component
public class AccountStatusFilter extends OncePerRequestFilter {

	/** Always present in the application; only web-slice tests load the filter without a database. */
	private final ObjectProvider<AccountAccess> access;

	public AccountStatusFilter(ObjectProvider<AccountAccess> access) {
		this.access = access;
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		return request.getRequestURI().startsWith("/api/v1/auth/");
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		AccountAccess accounts = access.getIfAvailable();
		if (accounts != null
				&& SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken token) {
			List<String> roles = token.getToken().getClaimAsStringList("roles");
			AccountAccess.State state = accounts.of(UUID.fromString(token.getToken().getSubject()),
					roles == null ? List.of() : roles);
			if (state == AccountAccess.State.CLOSED) {
				refuse(response, 401, "UNAUTHORIZED");
				return;
			}
			if (state == AccountAccess.State.SUSPENDED) {
				refuse(response, 403, "FORBIDDEN");
				return;
			}
		}
		chain.doFilter(request, response);
	}

	private static void refuse(HttpServletResponse response, int status, String code) throws IOException {
		response.setStatus(status);
		response.setContentType(MediaType.APPLICATION_JSON_VALUE);
		response.setCharacterEncoding("UTF-8");
		response.getWriter().write("{\"success\":false,\"error\":{\"code\":\"" + code
				+ "\",\"message\":\"This account is unavailable\"}}");
	}
}
