package com.helper_backend.config;

import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;

/** The one table of who may call what. Ownership of individual records is checked in the services. */
final class SecurityRules {

	private SecurityRules() {
	}

	static void apply(AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry auth) {
		auth
			.requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
			// Pre-login auth steps. Logout is NOT listed: it requires a valid access token.
			.requestMatchers(HttpMethod.POST,
				"/api/v1/auth/check-phone",
				"/api/v1/auth/send-otp",
				"/api/v1/auth/verify-otp",
				"/api/v1/auth/refresh",
				"/api/v1/auth/worker/check-phone",
				"/api/v1/auth/worker/verify-otp",
				"/api/v1/auth/admin/verify-otp",
				// Email, password and authenticator code; refresh and logout use the HttpOnly cookie.
				"/api/v1/auth/admin/login",
				"/api/v1/auth/admin/refresh",
				"/api/v1/auth/admin/logout").permitAll()
			// Authenticated by an HMAC signature instead of a user token.
			.requestMatchers(HttpMethod.POST, "/api/v1/payments/webhook").permitAll()
			.requestMatchers(HttpMethod.GET, "/api/v1/system/ping", "/api/v1/app/config").permitAll()
			// A trusted person opens a shared visit with the secret token in the body.
			.requestMatchers(HttpMethod.POST, "/api/v1/shared/visit").permitAll()
			.requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info").permitAll()
			// Served only when springdoc is enabled (never in the prod profile).
			.requestMatchers("/v3/api-docs", "/v3/api-docs/**", "/v3/api-docs.yaml", "/swagger-ui/**",
				"/swagger-ui.html").permitAll()
			.requestMatchers("/api/v1/admin/**").hasRole("ADMIN")
			.requestMatchers("/api/v1/experts/**").hasRole("HELPER")
			.requestMatchers("/api/v1/bookings/**", "/api/v1/bookings", "/api/v1/booking/**", "/api/v1/wallet/**",
				"/api/v1/wallet", "/api/v1/payments/**", "/api/v1/refunds", "/api/v1/users/me/addresses",
				"/api/v1/users/me/addresses/**", "/api/v1/customers/**", "/api/v1/support/messages")
				.hasRole("CUSTOMER")
			.anyRequest().authenticated();
	}
}
