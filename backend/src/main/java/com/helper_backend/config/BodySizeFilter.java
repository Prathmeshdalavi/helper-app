package com.helper_backend.config;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Caps every request body that is not a file upload (uploads have their own multipart limits). Without
 * it a JSON body is read whole into memory, and a few large ones sent at once to a public endpoint ran
 * the server out of memory. A declared size over the cap is refused before reading; a body without a
 * declared size stops being read at the cap and is refused as malformed.
 *
 * <p>It runs before the security chain, which is where CORS headers are normally added, so a refusal adds
 * them itself from the same CORS configuration: an allowed origin can read the 413, any other gets none.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class BodySizeFilter extends OncePerRequestFilter {

	private final long maxBytes;
	private final CorsConfigurationSource cors;

	public BodySizeFilter(@Value("${platform.http.max-body-bytes:1048576}") long maxBytes,
			@Qualifier("corsConfigurationSource") CorsConfigurationSource cors) {
		this.maxBytes = maxBytes;
		this.cors = cors;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		String type = request.getContentType();
		if (type != null && type.toLowerCase(Locale.ROOT).startsWith(MediaType.MULTIPART_FORM_DATA_VALUE)) {
			chain.doFilter(request, response);
			return;
		}
		if (request.getContentLengthLong() > maxBytes) {
			allowOrigin(request, response);
			response.setStatus(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
			response.setContentType(MediaType.APPLICATION_JSON_VALUE);
			response.setCharacterEncoding("UTF-8");
			response.setHeader("Connection", "close");
			response.getWriter().write("{\"success\":false,\"error\":{\"code\":\"VALIDATION_FAILED\","
					+ "\"message\":\"The request is too large\"},\"timestamp\":\"" + Instant.now() + "\"}");
			return;
		}
		chain.doFilter(new Capped(request, maxBytes), response);
	}

	/** The headers the CORS filter would add to an actual request from an allowed origin; none otherwise. */
	private void allowOrigin(HttpServletRequest request, HttpServletResponse response) {
		String origin = request.getHeader("Origin");
		CorsConfiguration config = origin == null ? null : cors.getCorsConfiguration(request);
		String allowed = config == null ? null : config.checkOrigin(origin);
		response.addHeader("Vary", "Origin");
		if (allowed == null) {
			return;
		}
		response.setHeader("Access-Control-Allow-Origin", allowed);
		if (config.getExposedHeaders() != null && !config.getExposedHeaders().isEmpty()) {
			response.setHeader("Access-Control-Expose-Headers", String.join(", ", config.getExposedHeaders()));
		}
		if (Boolean.TRUE.equals(config.getAllowCredentials())) {
			response.setHeader("Access-Control-Allow-Credentials", "true");
		}
	}

	/** Reads at most the cap; past it the read fails, which the JSON reader reports as a bad body. */
	private static final class Capped extends HttpServletRequestWrapper {

		private final long max;
		private ServletInputStream stream;

		Capped(HttpServletRequest request, long max) {
			super(request);
			this.max = max;
		}

		@Override
		public BufferedReader getReader() throws IOException {
			String name = getCharacterEncoding();
			return new BufferedReader(new InputStreamReader(getInputStream(),
					name == null ? StandardCharsets.UTF_8 : Charset.forName(name)));
		}

		@Override
		public ServletInputStream getInputStream() throws IOException {
			if (stream == null) {
				ServletInputStream in = super.getInputStream();
				stream = new ServletInputStream() {
					private long read;

					private int count(int n) throws IOException {
						if (n > 0 && (read += n) > max) {
							throw new IOException("Request body is larger than " + max + " bytes");
						}
						return n;
					}

					@Override
					public int read() throws IOException {
						int b = in.read();
						if (b >= 0) {
							count(1);
						}
						return b;
					}

					@Override
					public int read(byte[] b, int off, int len) throws IOException {
						return count(in.read(b, off, len));
					}

					@Override
					public boolean isFinished() {
						return in.isFinished();
					}

					@Override
					public boolean isReady() {
						return in.isReady();
					}

					@Override
					public void setReadListener(ReadListener listener) {
						in.setReadListener(listener);
					}
				};
			}
			return stream;
		}
	}
}
