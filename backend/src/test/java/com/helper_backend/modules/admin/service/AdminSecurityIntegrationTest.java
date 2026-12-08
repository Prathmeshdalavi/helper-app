package com.helper_backend.modules.admin.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import com.helper_backend.IntegrationTestSupport;

/** Email, password and authenticator sign-in, role limits, idle timeout and maker-checker. */
@TestPropertySource(properties = { "rules.maker-checker=true", "rules.payout-destination-hold=24h" })
class AdminSecurityIntegrationTest extends IntegrationTestSupport {

	private static final String PASSWORD = "a-long-test-password";

	@Autowired
	AdminAuthService adminAuth;

	private record Admin(Login login, String email, String secret, String code) {
	}

	private Admin signInAs(String role) throws Exception {
		String email = "admin-" + UUID.randomUUID() + "@example.test";
		String phone = randomPhone();
		UUID id = adminAuth.create(phone, email, PASSWORD, role);
		String credentials = "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"";
		String secret = post1(credentials + "}").ok().at("$.data.secret");
		String code = Totp.code(Totp.decode(secret), Instant.now().getEpochSecond() / 30);
		var response = mvc.perform(MockMvcRequestBuilders.post("/api/v1/auth/admin/login").contentType(MediaType.APPLICATION_JSON)
				.content(credentials + ",\"code\":\"" + code + "\"}")).andReturn().getResponse();
		assertThat(response.getHeader("Set-Cookie")).contains("HttpOnly").contains("SameSite=Strict");
		assertThat(response.getContentAsString()).doesNotContain("refreshToken");
		String access = com.jayway.jsonpath.JsonPath.read(response.getContentAsString(), "$.data.accessToken");
		return new Admin(new Login(phone, id, access, null), email, secret, code);
	}

	private Reply post1(String body) {
		return post("/auth/admin/login", null, body);
	}

	@Test
	void signInNeedsPasswordAndCodeAndEachRoleIsLimited() throws Exception {
		Admin finance = signInAs("FINANCE");
		get("/admin/ledger/trial-balance", finance.login()).ok();
		get("/admin/kyc", finance.login()).fails(403, "FORBIDDEN");

		String credentials = "{\"email\":\"" + finance.email() + "\",\"password\":\"" + PASSWORD + "\"";
		post1(credentials + "}").fails(401, "UNAUTHORIZED"); // a code is required once enrolled
		post1(credentials + ",\"code\":\"" + finance.code() + "\"}").fails(401, "UNAUTHORIZED"); // no replay
		post1("{\"email\":\"" + finance.email() + "\",\"password\":\"wrong-password-here\"}")
				.fails(401, "UNAUTHORIZED");

		assertThat(jdbc.queryForObject("select password_hash from admin_accounts where user_id = ?", String.class,
				finance.login().id())).startsWith("$argon2id$");

		jdbc.update("update admin_sessions set last_seen_at = now() - interval '16 minutes' where user_id = ?",
				finance.login().id());
		get("/admin/ledger/trial-balance", finance.login()).fails(401, "UNAUTHORIZED");
	}

	@Test
	void aPayoutNeedsASecondPersonAndWaitsAfterTheAccountChanges() throws Exception {
		Login maker = admin();
		Admin checker = signInAs("FINANCE");
		Login expert = onlineExpert(maker);
		put("/experts/me/payout-account", expert, "{\"kind\":\"UPI\",\"upiId\":\"first@okbank\"}").ok();
		jdbc.update("insert into earning_entries (expert_id, type, amount_paise, occurred_on) "
				+ "values (?, 'JOB', 100000, current_date)", expert.id());

		String payout = money("/admin/experts/" + expert.id() + "/payouts", maker, "{\"amount\":500}").ok()
				.at("$.data.id");
		put("/admin/payouts/" + payout, maker, "{\"status\":\"paid\"}").fails(409, "INVALID_STATE");
		post("/admin/payouts/" + payout + "/approve", maker, null).fails(409, "INVALID_STATE");
		post("/admin/payouts/" + payout + "/approve", checker.login(), null).ok();

		put("/experts/me/payout-account", expert, "{\"kind\":\"UPI\",\"upiId\":\"second@okbank\"}").ok();
		put("/admin/payouts/" + payout, maker, "{\"status\":\"paid\"}").fails(409, "INVALID_STATE");
		jdbc.update("update payout_accounts set hold_until = now() - interval '1 second' where expert_id = ?",
				expert.id());
		put("/admin/payouts/" + payout, maker, "{\"status\":\"paid\"}").ok();

		assertThat(jdbc.queryForObject("select sum(l.debit_paise) from ledger_lines l "
				+ "join ledger_journals j on j.id = l.journal_id where j.event_key = ?", Long.class,
				"payout:" + payout)).isEqualTo(50_000L);
		assertThat(jdbc.queryForObject("select verification_status from payout_accounts where expert_id = ?",
				String.class, expert.id())).isEqualTo("PENDING");
	}
}
