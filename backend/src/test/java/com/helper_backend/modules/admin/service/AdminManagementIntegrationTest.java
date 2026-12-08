package com.helper_backend.modules.admin.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import com.helper_backend.IntegrationTestSupport;
import com.helper_backend.modules.configuration.ConfigurationService;
import com.helper_backend.modules.configuration.ConfigurationService.Target;

/** The admin management API, driven over HTTP with real email, password and authenticator sign-ins. */
class AdminManagementIntegrationTest extends IntegrationTestSupport {

	private static final String PASSWORD = "a-long-test-password";
	private static final String FEE = "pricing.platform-fee-paise";

	@Autowired
	private AdminAuthService adminAuth;
	@Autowired
	private ConfigurationService configuration;

	private final List<String> zonesToClose = new ArrayList<>();
	private Login cleaner;
	private Login approver;

	@AfterEach
	void cleanUp() {
		zonesToClose.forEach(id -> jdbc.update("update service_zones set active = false where id = ?::uuid", id));
		zonesToClose.clear();
		jdbc.update("update config_versions set status = 'WITHDRAWN' where status in ('DRAFT', 'PENDING_APPROVAL')");
		if (cleaner != null) {
			// Remove every global override this test activated, so other tests see the shipped values.
			for (String key : jdbc.queryForList("select distinct setting_key from config_versions where created_by in "
					+ "(?, ?) and status = 'APPROVED'", String.class, cleaner.id(), approver.id())) {
				UUID id = configuration.draft(cleaner.id(), key, Target.GLOBAL, null, null, "test clean up");
				configuration.submit(cleaner.id(), id);
				configuration.approve(approver.id(), id, null, true);
			}
			cleaner = null;
		}
	}

	private Login signIn(String role) {
		String email = "admin-" + UUID.randomUUID() + "@example.test";
		String phone = randomPhone();
		UUID id = adminAuth.create(phone, email, PASSWORD, role);
		return login(phone, id, email, PASSWORD);
	}

	private Login login(String phone, UUID id, String email, String password) {
		String credentials = "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"";
		String secret = post("/auth/admin/login", null, credentials + "}").ok().at("$.data.secret");
		String code = Totp.code(Totp.decode(secret), Instant.now().getEpochSecond() / 30);
		String access = post("/auth/admin/login", null, credentials + ",\"code\":\"" + code + "\"}").ok()
				.at("$.data.accessToken");
		return new Login(phone, id, access, email);
	}

	private MockHttpServletResponse download(String path, Login who) throws Exception {
		return mvc.perform(MockMvcRequestBuilders.get("/api/v1" + path)
				.header("Authorization", "Bearer " + who.access())).andReturn().getResponse();
	}

	@Test
	void eachRoleSeesOnlyItsOwnWork() {
		Login auditor = signIn("AUDITOR");
		get("/admin/records/ledger", auditor).ok();
		get("/admin/records/audit-log", auditor).ok();
		get("/admin/dashboard", auditor).ok();
		get("/admin/records/complaints", auditor).fails(403, "FORBIDDEN");
		post("/admin/announcements", auditor, "{\"kind\":\"info\",\"title\":\"a\",\"body\":\"b\"}").fails(403, "FORBIDDEN");
		post("/admin/config/drafts", auditor, draft(FEE, "1100")).fails(403, "FORBIDDEN");
		put("/admin/coupons", auditor, "{}").fails(403, "FORBIDDEN");

		Login marketing = signIn("MARKETING");
		get("/admin/records/coupons", marketing).ok();
		post("/admin/announcements", marketing, "{\"kind\":\"info\",\"title\":\"a\",\"body\":\"b\"}").ok();
		get("/admin/records/payments", marketing).fails(403, "FORBIDDEN");
		get("/admin/records/customers", marketing).fails(403, "FORBIDDEN");
		get("/admin/reports/revenue-by-day", marketing).fails(403, "FORBIDDEN");
		post("/admin/config/drafts", marketing, draft(FEE, "1100")).fails(403, "FORBIDDEN");
		assertThat(get("/admin/dashboard", marketing).ok().body()).doesNotContain("platformRevenue");

		Login support = signIn("SUPPORT");
		get("/admin/records/customers", support).ok();
		get("/admin/records/admins", support).fails(403, "FORBIDDEN");
		put("/admin/accounts/" + support.id(), support, "{\"role\":\"SUPER_ADMIN\"}").fails(403, "FORBIDDEN");
		assertThat(get("/admin/me", support).ok().<List<String>>at("$.data.permissions"))
				.contains("support:write").doesNotContain("finance:read", "accounts:write");
	}

	@Test
	void accessChangesApplyAtOnceAndAResetLoginCannotApprove() {
		Login boss = signIn("SUPER_ADMIN");
		Login other = signIn("FINANCE");
		get("/admin/records/payments", other).ok();

		put("/admin/accounts/" + boss.id(), boss, "{\"active\":false}").fails(409, "INVALID_STATE");
		put("/admin/accounts/" + other.id(), boss, "{\"role\":\"SUPPORT\"}").ok();
		get("/admin/records/payments", other).fails(401, "UNAUTHORIZED"); // the old session is ended

		String phone = randomPhone();
		String email = "new-" + UUID.randomUUID() + "@example.test";
		String made = post("/admin/accounts", boss, "{\"phone\":\"" + phone + "\",\"email\":\"" + email
				+ "\",\"password\":\"" + PASSWORD + "\",\"role\":\"FINANCE\"}").ok().at("$.data.id");
		Login fresh = login(phone, UUID.fromString(made), email, PASSWORD);
		String version = post("/admin/config/drafts", boss, draft(FEE, "1100")).ok().at("$.data.id");
		post("/admin/config/versions/" + version + "/submit", boss, null).ok();
		assertThat(post("/admin/config/versions/" + version + "/approve", fresh, "{}").fails(403, "FORBIDDEN").body())
				.contains("cannot approve yet");
		post("/admin/config/versions/" + version + "/withdraw", boss, null).ok();

		call(HttpMethod.DELETE, "/admin/accounts/" + made + "/sessions", boss, null).ok();
		get("/admin/records/payments", fresh).fails(401, "UNAUTHORIZED");

		post("/admin/accounts/" + made + "/reset-credentials", boss, "{\"password\":\"another-long-password\"}").ok();
		post("/auth/admin/login", null, "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}")
				.fails(401, "UNAUTHORIZED");
		put("/admin/accounts/" + made, boss, "{\"active\":false}").ok();
		post("/auth/admin/login", null, "{\"email\":\"" + email + "\",\"password\":\"another-long-password\"}")
				.fails(401, "UNAUTHORIZED");

		post("/admin/me/password", boss, "{\"currentPassword\":\"wrong-password-xx\",\"newPassword\":\"next-long-password\"}")
				.fails(400, "VALIDATION_FAILED");
		post("/admin/me/password", boss, "{\"currentPassword\":\"" + PASSWORD + "\",\"newPassword\":\"next-long-password\"}")
				.ok();
		get("/admin/me", boss).ok(); // the session that changed it stays
	}

	@Test
	void aPriceChangeGoesThroughTwoPeopleAndLeavesOldBookingsAlone() {
		Login maker = signIn("FINANCE");
		Login checker = signIn("FINANCE");
		Login operations = signIn("OPERATIONS");
		cleaner = maker;
		approver = checker;
		Login customer = customer();
		String before = instantBooking(customer, null);
		int oldTotal = jdbc.queryForObject("select total_paise from bookings where id = ?::uuid", Integer.class, before);

		get("/admin/config/settings/" + FEE, maker).ok();
		assertThat(get("/admin/config/settings?module=pricing", maker).ok().<List<String>>at("$.data[*].key"))
				.contains(FEE);
		assertThat(get("/admin/config/settings?status=FUTURE", maker).ok().<List<String>>at("$.data[*].status"))
				.isNotEmpty().containsOnly("FUTURE");
		var check = post("/admin/config/preview", maker, draft(FEE, "2500")).ok();
		assertThat(check.<Boolean>at("$.data.valid")).isTrue();
		assertThat(check.<Boolean>at("$.data.needsSecondApprover")).isTrue();
		post("/admin/config/preview", maker, draft(FEE, "-1")).fails(400, "VALIDATION_FAILED");
		assertThat(post("/admin/config/preview", maker, draft("booking.min-minutes", "481")).status()).isEqualTo(400);

		post("/admin/config/drafts", operations, draft(FEE, "2500")).fails(403, "FORBIDDEN");
		String version = post("/admin/config/drafts", maker, draft(FEE, "2500")).ok().at("$.data.id");
		post("/admin/config/versions/" + version + "/submit", maker, null).ok();
		post("/admin/config/versions/" + version + "/approve", maker, "{}").fails(403, "FORBIDDEN");
		post("/admin/config/versions/" + version + "/approve", operations, "{}").fails(403, "FORBIDDEN");
		assertThat(post("/admin/config/versions/" + version + "/approve", checker, "{\"note\":\"ok\"}").ok()
				.<String>at("$.data.state")).isEqualTo("ACTIVE");
		assertThat(get("/admin/config/settings/" + FEE, maker).ok().<String>at("$.data.value")).isEqualTo("2500");

		String after = instantBooking(customer(), null);
		assertThat(jdbc.queryForObject("select platform_fee_paise from bookings where id = ?::uuid", Integer.class,
				after)).isEqualTo(2500);
		assertThat(jdbc.queryForObject("select total_paise from bookings where id = ?::uuid", Integer.class, before))
				.isEqualTo(oldTotal);
		assertThat(get("/admin/bookings/" + before + "/money", maker).ok().number("$.data.price.platformFeePaise"))
				.isEqualTo(1000);

		String undo = post("/admin/config/versions/" + version + "/rollback", maker, "{\"reason\":\"undo\"}").ok()
				.at("$.data.id");
		post("/admin/config/versions/" + undo + "/submit", maker, null).ok();
		post("/admin/config/versions/" + undo + "/approve", checker, "{}").ok();
		assertThat(get("/admin/config/settings/" + FEE, maker).ok().<String>at("$.data.value")).isEqualTo("1000");
		assertThat(get("/admin/config/settings/" + FEE + "/history", maker).ok().<List<String>>at("$.data[*].state"))
				.contains("ACTIVE", "SUPERSEDED");

		// Undoing a change that has not started yet means it never starts.
		String later = post("/admin/config/drafts", maker, "{\"key\":\"" + FEE + "\",\"value\":\"3000\",\"reason\":\"x\","
				+ "\"effectiveFrom\":\"" + Instant.now().plusSeconds(86_400) + "\"}").ok().at("$.data.id");
		post("/admin/config/versions/" + later + "/submit", maker, null).ok();
		assertThat(post("/admin/config/versions/" + later + "/approve", checker, "{}").ok().<String>at("$.data.state"))
				.isEqualTo("SCHEDULED");
		String cancel = post("/admin/config/versions/" + later + "/rollback", maker, "{\"reason\":\"cancel\"}").ok()
				.at("$.data.id");
		post("/admin/config/versions/" + cancel + "/submit", maker, null).ok();
		post("/admin/config/versions/" + cancel + "/approve", checker, "{}").ok();
		assertThat(get("/admin/config/settings/" + FEE + "?at=" + Instant.now().plusSeconds(2 * 86_400), maker).ok()
				.<String>at("$.data.value")).isNotEqualTo("3000");
	}

	@Test
	void optionPricesCanBeChangedWithoutARelease() {
		Login maker = signIn("FINANCE");
		Login checker = signIn("FINANCE");
		cleaner = maker;
		approver = checker;
		Login customer = customer();
		String key = "pricing.instant-option-prices";
		String version = post("/admin/config/drafts", maker, draft(key, "60:17700")).ok().at("$.data.id");
		post("/admin/config/versions/" + version + "/submit", maker, null).ok();
		post("/admin/config/versions/" + version + "/approve", checker, "{}").fails(409, "INVALID_STATE");
		post("/admin/config/versions/" + version + "/approve", checker, "{\"appsAreReady\":true}").ok();
		String booking = instantBooking(customer, null);
		assertThat(jdbc.queryForObject("select service_paise - case when service_paise > 17700 then 1000 else 0 end "
				+ "from bookings where id = ?::uuid", Integer.class, booking)).isEqualTo(17700);
	}

	@Test
	void thePricingPreviewUsesTheEngineAndSavesNothing() {
		Login finance = signIn("FINANCE");
		long versions = jdbc.queryForObject("select count(*) from config_versions", Long.class);
		String body = "{\"serviceTitle\":\"Cleaning\",\"kind\":\"INSTANT\",\"minutes\":60,"
				+ "\"startAt\":\"2027-01-06T06:30:00Z\",\"changes\":{\"pay.model\":\"PLATFORM_PERCENT\","
				+ "\"pay.platform-commission-bp\":\"2000\",\"pricing.gateway-expense-bp\":\"200\"}}";
		var r = post("/admin/pricing/preview", finance, body).ok();
		double total = r.number("$.data.proposed.customerTotalPaise");
		double service = r.number("$.data.proposed.servicePricePaise");
		double fee = r.number("$.data.proposed.platformFeePaise");
		double tax = r.number("$.data.proposed.taxPaise");
		double worker = r.number("$.data.proposed.workerEarningsPaise");
		double gross = r.number("$.data.proposed.platformGrossRevenuePaise");
		double gateway = r.number("$.data.proposed.gatewayExpensePaise");
		assertThat(total).isEqualTo(service + fee + r.number("$.data.proposed.travelPaise") + tax);
		assertThat(worker).isEqualTo(Math.floor(service * 0.8 + 0.5));
		assertThat(r.number("$.data.proposed.platformCommissionPaise")).isEqualTo(service - worker);
		assertThat(gross).isEqualTo(total - tax - worker);
		assertThat(gateway).isEqualTo(Math.floor(total * 0.02 + 0.5));
		assertThat(r.number("$.data.proposed.platformNetEstimatePaise")).isEqualTo(gross - gateway);
		assertThat(r.number("$.data.current.gatewayExpensePaise")).isZero();
		assertThat(r.<Boolean>at("$.data.saved")).isFalse();
		assertThat(jdbc.queryForObject("select count(*) from config_versions", Long.class)).isEqualTo(versions);

		post("/admin/pricing/preview", finance, body.replace("\"2000\"", "\"10001\"")).fails(400, "VALIDATION_FAILED");
		post("/admin/pricing/preview", finance, body.replace("\"minutes\":60", "\"minutes\":61"))
				.fails(400, "VALIDATION_FAILED");
		post("/admin/pricing/preview", finance, body.replace("Cleaning", "Nothing")).fails(404, "NOT_FOUND");
	}

	@Test
	void listsArePagedFilteredMaskedAndExportable() throws Exception {
		Login boss = signIn("SUPER_ADMIN");
		Login customer = customer();
		instantBooking(customer, null);

		var page = get("/admin/records/customers", boss).ok();
		assertThat(page.<Integer>at("$.data.size")).isEqualTo(25);
		var found = get("/admin/records/customers?q=" + customer.phone(), boss).ok();
		assertThat(found.<Integer>at("$.data.total")).isEqualTo(1);
		assertThat(found.body()).doesNotContain(customer.phone()).contains("******" + customer.phone().substring(6));
		assertThat(get("/admin/records/bookings?customerId=" + customer.id() + "&sort=-total&size=1", boss).ok()
				.<Integer>at("$.data.total")).isEqualTo(1);
		assertThat(get("/admin/records/bookings?from=2001-01-01&to=2001-01-02", boss).ok().<Integer>at("$.data.total"))
				.isZero();
		assertThat(get("/admin/records/bookings?q=%25'%3B drop table bookings--", boss).ok()
				.<Integer>at("$.data.total")).isZero();
		get("/admin/records/bookings?sort=password_hash", boss).fails(400, "VALIDATION_FAILED");
		get("/admin/records/bookings?secret=1", boss).fails(400, "VALIDATION_FAILED");
		get("/admin/records/bookings?size=101", boss).fails(400, "VALIDATION_FAILED");
		get("/admin/records/nothing", boss).fails(404, "NOT_FOUND");
		assertThat(get("/admin/records/admins", boss).ok().body()).doesNotContain("password").doesNotContain("totp_secret");

		// Every declared list must run, with its default order and with a search where it has one.
		Map<String, Map<String, Object>> lists = get("/admin/records", boss).ok().at("$.data");
		lists.forEach((name, info) -> {
			get("/admin/records/" + name, boss).ok();
			if ((Boolean) info.get("searchable")) {
				get("/admin/records/" + name + "?q=zz", boss).ok();
			}
			((List<?>) info.get("filters")).forEach(f -> get("/admin/records/" + name + "?" + f + "=x", boss).ok());
		});

		var csv = download("/admin/records/customers?format=csv&q=" + customer.phone(), boss);
		assertThat(csv.getStatus()).isEqualTo(200);
		assertThat(csv.getContentType()).startsWith("text/csv");
		assertThat(csv.getContentAsString()).contains("name").doesNotContain(customer.phone());
		var xlsx = download("/admin/records/bookings?format=xlsx", boss);
		assertThat(new ZipInputStream(new ByteArrayInputStream(xlsx.getContentAsByteArray())).getNextEntry().getName())
				.isEqualTo("[Content_Types].xml");
		assertThat(download("/admin/reports/reconciliation?format=pdf", boss).getContentAsString()).startsWith("%PDF-1.5")
				.endsWith("%%EOF");
		assertThat(jdbc.queryForObject("select count(*) from audit_log where actor_id = ? and action = 'EXPORTED'",
				Long.class, boss.id())).isEqualTo(3);
		for (int i = 0; i < 7; i++) {
			download("/admin/records/zones?format=csv", boss);
		}
		assertThat(download("/admin/records/zones?format=csv", boss).getStatus()).isEqualTo(429);

		for (String report : List.of("revenue-by-day", "revenue-by-service", "worker-earnings", "tax", "refunds",
				"reconciliation")) {
			get("/admin/reports/" + report, boss).ok();
		}
		assertThat(get("/admin/reports/reconciliation", boss).ok().<Boolean>at("$.data[0].ok")).isTrue();
		get("/admin/reports/tax?from=2001-01-01&to=2027-01-01", boss).fails(400, "VALIDATION_FAILED");
		get("/admin/dashboard", boss).ok().at("$.data.money.platformRevenue");
		get("/admin/users/" + customer.id(), boss).ok();
		get("/admin/experts/" + onlineExpert(admin()).id(), boss).ok().at("$.data.level");
	}

	/** The spreadsheet formats must keep Devanagari text; the PDF is covered by PdfExportTest. */
	@Test
	void hindiAndMarathiSurviveTheApiAndSpreadsheetExports() throws Exception {
		// A dashboard on its own origin can send what money routes need and read what downloads return.
		var preflight = mvc.perform(MockMvcRequestBuilders.options("http://api.example.test/api/v1/admin/records/zones")
				.header("Origin", "http://localhost").header("Access-Control-Request-Method", "GET")
				.header("Access-Control-Request-Headers", "authorization,idempotency-key")).andReturn().getResponse();
		assertThat(preflight.getStatus()).isEqualTo(200);
		var crossOrigin = mvc.perform(MockMvcRequestBuilders.get("http://api.example.test/api/v1/app/config")
				.header("Origin", "http://localhost")).andReturn().getResponse();
		assertThat(crossOrigin.getHeader("Access-Control-Expose-Headers")).contains("X-Truncated",
				"Content-Disposition");

		Login boss = signIn("SUPER_ADMIN");
		String name = "प्रतीक्षा ऱ्हाणे ज़ोया";
		Login customer = customer();
		jdbc.update("update users set full_name = ? where id = ?", name, customer.id());
		String query = "/admin/records/customers?q=" + customer.phone();
		assertThat(new String(download(query, boss).getContentAsByteArray(), StandardCharsets.UTF_8)).contains(name);
		assertThat(new String(download(query + "&format=csv", boss).getContentAsByteArray(), StandardCharsets.UTF_8))
				.contains(name);
		try (var zip = new ZipInputStream(
				new ByteArrayInputStream(download(query + "&format=xlsx", boss).getContentAsByteArray()))) {
			String sheet = null;
			for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
				if (entry.getName().endsWith("sheet1.xml")) {
					sheet = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
				}
			}
			assertThat(sheet).contains(name);
		}
	}

	@Test
	void spreadsheetsCannotBeTrickedIntoRunningFormulas() {
		assertThat(new String(Exporter.csv(List.of("a", "b"), List.of(Map.of("a", "=HYPERLINK(\"x\")", "b", -5))),
				java.nio.charset.StandardCharsets.UTF_8)).contains("\"'=HYPERLINK(\"\"x\"\")\",-5");
	}

	@Test
	void zonesCanBeAddedForNewCitiesAndDrawn() {
		Login operations = signIn("OPERATIONS");
		Login boss = signIn("SUPER_ADMIN");
		String name = "Test " + UUID.randomUUID().toString().substring(0, 8);
		put("/admin/zones", operations, "{\"name\":\"" + name + "\",\"city\":\"Pune\",\"latitude\":18.52,"
				+ "\"longitude\":73.85,\"radiusKm\":3,\"active\":true}").ok();
		String id = jdbc.queryForObject("select id::text from service_zones where name = ?", String.class, name);
		zonesToClose.add(id);
		post("/admin/zones/" + id + "/boundary/approve", boss, null).fails(409, "INVALID_STATE");

		String square = "{\\\"type\\\":\\\"Polygon\\\",\\\"coordinates\\\":[[[73.80,18.50],[73.90,18.50],[73.90,18.56],"
				+ "[73.80,18.56],[73.80,18.50]]]}";
		assertThat(put("/admin/zones/" + id + "/boundary", operations, "{\"boundary\":\"" + square + "\"}").ok()
				.<String>at("$.data.boundaryStatus")).isEqualTo("PROVISIONAL");
		put("/admin/zones/" + id + "/boundary", operations, "{\"boundary\":\"{}\"}").fails(400, "VALIDATION_FAILED");
		post("/admin/zones/" + id + "/boundary/approve", operations, null).fails(403, "FORBIDDEN");
		assertThat(post("/admin/zones/" + id + "/boundary/approve", boss, null).ok()
				.<String>at("$.data.boundaryStatus")).isEqualTo("APPROVED");
		var lookup = get("/admin/zones/lookup?latitude=18.53&longitude=73.88", operations).ok();
		assertThat(lookup.<String>at("$.data.zone.city")).isEqualTo("Pune");

		String expected = System.getenv("TEST_EXPECT_POSTGIS");
		if (expected != null) {
			assertThat(lookup.<String>at("$.data.engine"))
					.isEqualTo(Boolean.parseBoolean(expected) ? "POSTGIS" : "APPLICATION");
		}
		if ("POSTGIS".equals(lookup.<String>at("$.data.engine"))) {
			assertThat(jdbc.queryForList("select indexname from pg_indexes where tablename = 'service_zones'",
					String.class)).contains("ix_zone_centre_spatial", "ix_zone_boundary_spatial");
			String crossed = "{\\\"type\\\":\\\"Polygon\\\",\\\"coordinates\\\":[[[73.8,18.5],[73.9,18.56],[73.9,18.5],"
					+ "[73.8,18.56],[73.8,18.5]]]}";
			put("/admin/zones/" + id + "/boundary", operations, "{\"boundary\":\"" + crossed + "\"}")
					.fails(400, "VALIDATION_FAILED");
		}
	}

	@Test
	void adminsActingAtTheSameMomentCannotBreakTheRules() throws Exception {
		Login maker = signIn("FINANCE");
		Login first = signIn("FINANCE");
		Login second = signIn("FINANCE");
		cleaner = maker;
		approver = first;
		String version = post("/admin/config/drafts", maker, draft("tips.max-paise", "300000")).ok().at("$.data.id");
		post("/admin/config/versions/" + version + "/submit", maker, null).ok();
		List<Callable<Integer>> approvals = List.of(
				() -> post("/admin/config/versions/" + version + "/approve", first, "{}").status(),
				() -> post("/admin/config/versions/" + version + "/approve", second, "{}").status());
		assertThat(together(approvals)).containsExactlyInAnyOrder(200, 409);

		Login a = signIn("SUPER_ADMIN");
		Login b = signIn("SUPER_ADMIN");
		List<Callable<Integer>> duel = List.of(
				() -> put("/admin/accounts/" + b.id(), a, "{\"active\":false}").status(),
				() -> put("/admin/accounts/" + a.id(), b, "{\"active\":false}").status());
		assertThat(together(duel).stream().filter(s -> s == 200).count()).isEqualTo(1);
		assertThat(jdbc.queryForObject("select count(*) from admin_accounts where user_id in (?, ?) and active",
				Long.class, a.id(), b.id())).isEqualTo(1);

		Login expert = onlineExpert(admin());
		jdbc.update("insert into earning_entries (expert_id, type, amount_paise, occurred_on) "
				+ "values (?, 'JOB', 100000, current_date)", expert.id());
		String key = key();
		Callable<Integer> payout = () -> post("/admin/experts/" + expert.id() + "/payouts", maker, "{\"amount\":100}",
				"Idempotency-Key", key).status();
		assertThat(together(List.of(payout, payout, payout))).containsOnly(200);
		assertThat(jdbc.queryForObject("select count(*) from payouts where expert_id = ?", Long.class, expert.id()))
				.isEqualTo(1);
		post("/admin/experts/" + expert.id() + "/payouts", maker, "{\"amount\":200}", "Idempotency-Key", key)
				.fails(409, "IDEMPOTENCY_CONFLICT");
	}

	@Test
	void theAuditLogCannotBeRewritten() {
		Login boss = signIn("SUPER_ADMIN");
		assertThatThrownBy(() -> jdbc.update("update audit_log set action = 'X' where actor_id = ?", boss.id()))
				.hasMessageContaining("cannot be changed");
		assertThatThrownBy(() -> jdbc.update("delete from audit_log where actor_id = ?", boss.id()))
				.hasMessageContaining("cannot be changed");
	}

	private static String draft(String key, String value) {
		return "{\"key\":\"" + key + "\",\"value\":\"" + value + "\",\"reason\":\"test\"}";
	}
}
