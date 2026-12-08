package com.helper_backend.modules.admin.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import com.helper_backend.IntegrationTestSupport;
import com.jayway.jsonpath.JsonPath;

/** An encoded spelling of an admin path must meet the same session and role checks as the plain one. */
class AdminPathGuardTest extends IntegrationTestSupport {

	@Autowired
	private AdminAuthService adminAuth;

	@Test
	void encodedPathsCannotSkipTheRoleOrSessionChecks() throws Exception {
		String email = "guard-" + UUID.randomUUID() + "@example.test";
		UUID id = adminAuth.create(randomPhone(), email, "a-long-test-password", "SUPPORT");
		String credentials = "{\"email\":\"" + email + "\",\"password\":\"a-long-test-password\"";
		String secret = post("/auth/admin/login", null, credentials + "}").ok().at("$.data.secret");
		String code = Totp.code(Totp.decode(secret), Instant.now().getEpochSecond() / 30);
		String access = post("/auth/admin/login", null, credentials + ",\"code\":\"" + code + "\"}").ok()
				.at("$.data.accessToken");

		assertThat(status("/api/v1/admin/ledger/trial-balance", access)).isEqualTo(403);
		assertThat(status("/api/v1/%61dmin/ledger/trial-balance", access)).isNotEqualTo(200);

		jdbc.update("update admin_sessions set revoked_at = now() where user_id = ?", id);
		assertThat(status("/api/v1/admin/complaints", access)).isEqualTo(401);
		assertThat(status("/api/v1/%61dmin/complaints", access)).isNotEqualTo(200);
	}

	private int status(String rawPath, String access) throws Exception {
		var response = mvc.perform(MockMvcRequestBuilders.get(URI.create(rawPath))
				.accept(MediaType.APPLICATION_JSON).header("Authorization", "Bearer " + access)).andReturn()
				.getResponse();
		if (response.getStatus() == 200) {
			JsonPath.read(response.getContentAsString(), "$.success");
		}
		return response.getStatus();
	}
}
