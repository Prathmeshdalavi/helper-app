package com.helper_backend.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/** The body cap without a server: which requests it lets through, and the CORS headers on a refusal. */
class BodySizeFilterTest {

	private static final String ALLOWED = "https://admin.example.test";
	private final Locale original = Locale.getDefault();

	@AfterEach
	void restoreLocale() {
		Locale.setDefault(original);
	}

	private static BodySizeFilter filter() {
		CorsConfiguration config = new CorsConfiguration();
		config.setAllowedOrigins(List.of(ALLOWED));
		config.setExposedHeaders(List.of("X-Request-Id", "Content-Disposition"));
		UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
		source.registerCorsConfiguration("/api/**", config);
		return new BodySizeFilter(1024, source);
	}

	private static MockHttpServletRequest big(String contentType) {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/check-phone");
		request.setContentType(contentType);
		request.setContent(new byte[4096]);
		return request;
	}

	@Test
	void anUploadIsLeftToItsOwnLimitsWhateverTheServerLanguage() throws Exception {
		// In Turkish, "MULTIPART".toLowerCase() gives a dotless "ı", which no longer matches.
		Locale.setDefault(Locale.forLanguageTag("tr-TR"));
		MockFilterChain chain = new MockFilterChain();
		MockHttpServletResponse response = new MockHttpServletResponse();

		filter().doFilter(big("MULTIPART/FORM-DATA; boundary=x"), response, chain);

		assertThat(response.getStatus()).isEqualTo(200);
		assertThat(chain.getRequest()).as("the upload reached the application").isNotNull();
	}

	@Test
	void aRefusalCanBeReadByAnAllowedOrigin() throws Exception {
		MockHttpServletRequest request = big("application/json");
		request.addHeader("Origin", ALLOWED);
		MockHttpServletResponse response = new MockHttpServletResponse();

		filter().doFilter(request, response, new MockFilterChain());

		assertThat(response.getStatus()).isEqualTo(413);
		assertThat(response.getHeader("Access-Control-Allow-Origin")).isEqualTo(ALLOWED);
		assertThat(response.getHeader("Access-Control-Expose-Headers")).contains("X-Request-Id");
		assertThat(response.getHeaders("Vary")).contains("Origin");
		assertThat(response.getHeader("Access-Control-Allow-Credentials")).isNull();
	}

	@Test
	void aRefusalGivesOtherOriginsNoCorsHeaders() throws Exception {
		MockHttpServletRequest request = big("application/json");
		request.addHeader("Origin", "https://evil.example");
		MockHttpServletResponse response = new MockHttpServletResponse();

		filter().doFilter(request, response, new MockFilterChain());

		assertThat(response.getStatus()).isEqualTo(413);
		assertThat(response.getHeader("Access-Control-Allow-Origin")).isNull();
		assertThat(response.getHeader("Access-Control-Expose-Headers")).isNull();
	}

	@Test
	void aRefusalWithoutAnOriginHasNoCorsHeaders() throws Exception {
		MockHttpServletResponse response = new MockHttpServletResponse();

		filter().doFilter(big("application/json"), response, new MockFilterChain());

		assertThat(response.getStatus()).isEqualTo(413);
		assertThat(response.getHeader("Access-Control-Allow-Origin")).isNull();
	}
}
