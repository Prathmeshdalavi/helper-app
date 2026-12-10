package com.helper_backend.modules.admin.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import com.helper_backend.IntegrationTestSupport;
import com.helper_backend.common.util.Hashes;
import com.helper_backend.config.AppProperties;

/** Every administrator address against every role, and one person's records against another person. */
class AdminSecurityMatrixTest extends IntegrationTestSupport {

	private static final String PASSWORD = "a-long-test-password";
	private static final List<String> ROLES = List.of("SUPER_ADMIN", "OPERATIONS", "FINANCE", "VERIFICATION", "SUPPORT",
			"MARKETING", "AUDITOR");

	@Autowired
	private AdminAuthService adminAuth;
	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	private RequestMappingHandlerMapping handlers;
	@Autowired
	private JwtEncoder jwt;
	@Autowired
	private AppProperties app;

	/** "METHOD path" to the roles allowed besides the super admin. Written out by hand, not read from the code. */
	private static final Map<String, Set<String>> MATRIX = new LinkedHashMap<>();

	private static void allow(String roles, String... endpoints) {
		Set<String> set = roles.isEmpty() ? Set.of() : Set.of(roles.split(" "));
		for (String endpoint : endpoints) {
			MATRIX.put(endpoint, set);
		}
	}

	static {
		allow("OPERATIONS FINANCE VERIFICATION SUPPORT MARKETING AUDITOR", "GET me", "GET me/sessions",
				"DELETE me/sessions/{id}", "POST me/password", "GET records", "GET records/{name}", "GET dashboard",
				"GET config/settings", "GET config/settings/{key}", "GET config/settings/{key}/history",
				"GET config/versions/{id}", "POST config/preview");
		allow("OPERATIONS FINANCE VERIFICATION SUPPORT MARKETING", "POST config/drafts",
				"POST config/versions/{id}/submit", "POST config/versions/{id}/approve",
				"POST config/versions/{id}/reject", "POST config/versions/{id}/withdraw",
				"POST config/versions/{id}/rollback");
		allow("", "POST accounts", "PUT accounts/{id}", "POST accounts/{id}/reset-credentials",
				"DELETE accounts/{id}/sessions", "POST security/reencrypt");
		allow("AUDITOR", "GET accounts/roles", "GET audit-log");
		allow("OPERATIONS FINANCE MARKETING AUDITOR", "POST pricing/preview", "GET zones", "GET zones/{id}",
				"GET zones/lookup", "GET coupons");
		allow("OPERATIONS FINANCE MARKETING", "PUT coupons");
		allow("OPERATIONS", "PUT zones", "PUT zones/{id}/boundary", "POST zones/{id}/boundary/approve",
				"PUT leaves/{id}", "POST overtime-slots", "PUT hospitals");
		allow("OPERATIONS AUDITOR", "GET leaves");
		allow("OPERATIONS MARKETING", "POST announcements");
		allow("OPERATIONS SUPPORT FINANCE AUDITOR", "GET bookings", "GET bookings/{id}", "GET bookings/{id}/money",
				"GET bookings/{id}/candidates");
		allow("OPERATIONS SUPPORT FINANCE", "GET bookings/{id}/photos/before", "GET bookings/{id}/photos/after");
		allow("OPERATIONS SUPPORT", "POST bookings/{id}/cancel", "POST bookings/{id}/assign", "PUT users/{id}/status",
				"GET safety-events", "POST safety-events/{id}/resolve", "GET incidents", "GET incidents/{id}/evidence",
				"GET incidents/{id}/evidence/{evidenceId}/photo", "POST incidents/{id}/resolve");
		allow("OPERATIONS SUPPORT", "POST bookings/{id}/reassign", "POST bookings/{id}/reschedule",
				"GET safety-events/{id}/emergency-contacts", "POST safety-events/{id}/acknowledge",
				"POST safety-events/{id}/escalate");
		allow("OPERATIONS SUPPORT AUDITOR", "GET users/{id}");
		allow("OPERATIONS VERIFICATION FINANCE AUDITOR", "GET experts", "GET experts/{id}");
		allow("OPERATIONS VERIFICATION FINANCE", "PUT experts/{id}/status", "PUT experts/{id}/insurance",
				"PUT experts/{id}/zones");
		allow("VERIFICATION", "GET kyc", "GET kyc/{expertId}/{type}/file", "PUT kyc/{expertId}/{type}",
				"GET kyc-reverification", "GET experts/{id}/onboarding", "PUT experts/{id}/onboarding",
				"PUT experts/{id}/references/{referenceId}/verify");
		allow("FINANCE", "POST experts/{id}/earnings", "POST experts/{id}/payouts", "POST payouts/{id}/approve",
				"PUT payouts/{id}");
		allow("FINANCE AUDITOR", "GET payouts", "GET ledger/trial-balance", "GET reports/{name}");
		allow("SUPPORT", "GET support/threads", "GET support/{customerId}/messages",
				"POST support/{customerId}/messages", "GET complaints", "PUT complaints/{id}");
	}

	private Login signIn(String role) {
		String email = "matrix-" + UUID.randomUUID() + "@example.test";
		String phone = randomPhone();
		UUID id = adminAuth.create(phone, email, PASSWORD, role);
		String credentials = "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"";
		String secret = post("/auth/admin/login", null, credentials + "}").ok().at("$.data.secret");
		String code = Totp.code(Totp.decode(secret), Instant.now().getEpochSecond() / 30);
		String access = post("/auth/admin/login", null, credentials + ",\"code\":\"" + code + "\"}").ok()
				.at("$.data.accessToken");
		return new Login(phone, id, access, email);
	}

	private Set<String> mapped(String prefix) {
		Set<String> found = new TreeSet<>();
		handlers.getHandlerMethods().keySet().forEach(info -> info.getPatternValues().forEach(pattern -> {
			if (pattern.startsWith(prefix)) {
				info.getMethodsCondition().getMethods()
						.forEach(m -> found.add(m.name() + " " + pattern.substring(prefix.length())));
			}
		}));
		return found;
	}

	private Reply attempt(String endpoint, Login who) {
		String[] parts = endpoint.split(" ");
		String path = parts[1].replace("{name}", "unknown").replace("{key}", "pricing.model")
				.replace("{type}", "aadhaar").replaceAll("\\{[^}]+}", UUID.randomUUID().toString());
		HttpMethod method = HttpMethod.valueOf(parts[0]);
		return call(method, "/admin/" + path, who, HttpMethod.GET.equals(method) ? null : "{}", "Idempotency-Key", key());
	}

	@Test
	void everyAdminAddressIsOpenOnlyToItsRoles() {
		assertThat(mapped("/api/v1/admin/")).as("a new admin address needs a line in this matrix")
				.containsExactlyInAnyOrderElementsOf(MATRIX.keySet());

		Login customer = customer();
		Login expert = newExpert();
		List<String> wrong = new ArrayList<>();
		MATRIX.keySet().forEach(endpoint -> {
			expect(wrong, "no token", endpoint, attempt(endpoint, null), 401);
			expect(wrong, "customer", endpoint, attempt(endpoint, customer), 403);
			expect(wrong, "expert", endpoint, attempt(endpoint, expert), 403);
		});
		for (String role : ROLES) {
			Login admin = signIn(role);
			// Changing one's own password would end this loop's session, so it is checked last.
			MATRIX.forEach((endpoint, roles) -> {
				boolean allowed = role.equals("SUPER_ADMIN") || roles.contains(role);
				Reply reply = attempt(endpoint, admin);
				if (reply.status() >= 500) {
					wrong.add(role + " " + endpoint + " broke: " + reply.status() + " " + reply.body());
				} else if (!allowed) {
					expect(wrong, role, endpoint, reply, 403);
				} else if (reply.status() == 401 || reply.status() == 429
						|| reply.body().contains("Your role does not include this")) {
					wrong.add(role + " " + endpoint + " refused: " + reply.status() + " " + reply.body());
				}
			});
		}
		assertThat(wrong).isEmpty();
	}

	private static void expect(List<String> wrong, String who, String endpoint, Reply reply, int status) {
		if (reply.status() != status) {
			wrong.add(who + " " + endpoint + " got " + reply.status() + " " + reply.body());
		}
	}

	@Test
	void expiredForgedAndEndedSessionsAreRefused() {
		Login boss = signIn("SUPER_ADMIN");
		UUID session = jdbc.queryForObject("select id from admin_sessions where user_id = ?", UUID.class, boss.id());
		get("/admin/me", boss).ok();

		get("/admin/me", token(boss, session, Instant.now().minus(1, ChronoUnit.HOURS))).fails(401, "UNAUTHORIZED");
		String[] parts = boss.access().split("\\.");
		String claims = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
		get("/admin/me", with(boss, parts[0] + "." + base64(claims.replace(boss.id().toString(),
				UUID.randomUUID().toString())) + "." + parts[2])).fails(401, "UNAUTHORIZED");
		get("/admin/me", with(boss, base64("{\"alg\":\"none\"}") + "." + parts[1] + ".")).fails(401, "UNAUTHORIZED");
		// A correctly signed token naming someone else's session is no good either.
		Login other = signIn("SUPPORT");
		get("/admin/me", token(other, session, Instant.now().plusSeconds(600))).fails(401, "UNAUTHORIZED");

		jdbc.update("update admin_sessions set last_seen_at = now() - interval '1 day' where id = ?", session);
		get("/admin/me", boss).fails(401, "UNAUTHORIZED");
		get("/admin/me", other).ok();
		jdbc.update("update admin_accounts set active = false where user_id = ?", other.id());
		get("/admin/me", other).fails(401, "UNAUTHORIZED");
	}

	private Login token(Login admin, UUID session, Instant expires) {
		JwtClaimsSet claims = JwtClaimsSet.builder().issuer(app.jwt().issuer()).subject(admin.id().toString())
				.claim("roles", List.of("ADMIN")).claim("sid", session.toString())
				.issuedAt(expires.minusSeconds(600)).expiresAt(expires).build();
		return with(admin, jwt.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
				.getTokenValue());
	}

	private static Login with(Login who, String access) {
		return new Login(who.phone(), who.id(), access, who.refresh());
	}

	private static String base64(String text) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
	}

	@Test
	void signInNeedsTheSecondFactorAndLocksAfterRepeatedMistakes() {
		String email = "mfa-" + UUID.randomUUID() + "@example.test";
		adminAuth.create(randomPhone(), email, PASSWORD, "SUPPORT");
		String credentials = "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"";
		Reply setup = post("/auth/admin/login", null, credentials + "}").ok();
		assertThat(setup.body()).doesNotContain("accessToken");
		String code = Totp.code(Totp.decode(setup.at("$.data.secret")), Instant.now().getEpochSecond() / 30);
		post("/auth/admin/login", null, credentials + ",\"code\":\"" + code + "\"}").ok();
		// Once enrolled, the secret is never handed out again and a used code cannot be replayed.
		assertThat(post("/auth/admin/login", null, credentials + "}").fails(401, "UNAUTHORIZED").body())
				.doesNotContain("secret");
		post("/auth/admin/login", null, credentials + ",\"code\":\"" + code + "\"}").fails(401, "UNAUTHORIZED");
		for (int i = 0; i < 6; i++) {
			post("/auth/admin/login", null, "{\"email\":\"" + email + "\",\"password\":\"wrong-password-here\"}");
		}
		post("/auth/admin/login", null, credentials + "}").fails(429, "RATE_LIMITED");
	}

	@Test
	void listsResistInjectionAndNeverShowSecrets() {
		Login boss = signIn("SUPER_ADMIN");
		Set<String> names = get("/admin/records", boss).ok().<Map<String, Object>>at("$.data").keySet();
		assertThat(names).isNotEmpty();
		long admins = jdbc.queryForObject("select count(*) from admin_accounts", Long.class);
		List<String> payloads = List.of("%27%20OR%201%3D1--", "%27%3B%20DROP%20TABLE%20users%3B--", "%00", "%5C",
				"1%20UNION%20SELECT%20password_hash%20FROM%20admin_accounts");
		List<String> wrong = new ArrayList<>();
		for (String name : names) {
			// This sends far more than a person would; the limit itself is tested separately.
			jdbc.update("delete from auth_rate_limits where rl_key like ?", "admin-%");
			Reply list = get("/admin/records/" + name + "?size=100", boss).ok();
			String lower = list.body().toLowerCase();
			for (String secret : List.of("password", "totp", "secret", "tokenhash", "token_hash", "otphash", "{bcrypt}",
					"$2a$")) {
				if (lower.contains("\"" + secret) || (secret.startsWith("{") || secret.startsWith("$"))
						&& lower.contains(secret)) {
					wrong.add(name + " shows " + secret);
				}
			}
			for (String payload : payloads) {
				for (String parameter : List.of("q", "status", "sort", "from", "page", "size", "zone")) {
					Reply reply = call(HttpMethod.GET, "/admin/records/" + name + "?" + parameter + "=" + payload, boss,
							null);
					if (reply.status() >= 500) {
						wrong.add(name + "?" + parameter + "=" + payload + " broke");
					}
				}
			}
		}
		assertThat(wrong).isEmpty();
		assertThat(jdbc.queryForObject("select count(*) from admin_accounts", Long.class)).isEqualTo(admins);
		jdbc.queryForObject("select count(*) from users", Long.class);
	}

	@Test
	void badBodiesAreRefusedWithoutBreakingAnything() {
		Login boss = signIn("SUPER_ADMIN");
		List<String> bodies = List.of("[]", "not json", "{\"amount\":1e99,\"role\":123,\"status\":{},\"active\":\"maybe\"}",
				"{\"amount\":-1,\"reason\":\"" + "x".repeat(20_000) + "\",\"title\":\"\u0000\",\"name\":\"\u0000\"}");
		List<String> wrong = new ArrayList<>();
		MATRIX.keySet().stream().filter(e -> !e.startsWith("GET ") && !e.startsWith("DELETE ")
				&& !e.equals("POST security/reencrypt")).forEach(endpoint -> {
					String[] parts = endpoint.split(" ");
					String path = parts[1].replace("{key}", "pricing.model").replace("{type}", "aadhaar")
							.replaceAll("\\{[^}]+}", UUID.randomUUID().toString());
					for (String body : bodies) {
						Reply reply = call(HttpMethod.valueOf(parts[0]), "/admin/" + path, boss, body, "Idempotency-Key",
								key());
						if (reply.status() >= 500) {
							wrong.add(endpoint + " " + body.substring(0, Math.min(40, body.length())) + " -> " + reply.body());
						}
					}
				});
		assertThat(wrong).isEmpty();
	}

	@Test
	void aRunawayAdminClientIsSlowedDown() {
		Login auditor = signIn("AUDITOR");
		get("/admin/me", auditor).ok();
		String key = "admin-api:" + Hashes.sha256Hex(auditor.id().toString()).substring(0, 32);
		long minute = Instant.now().getEpochSecond() / 60 * 60;
		for (long start : new long[] { minute, minute + 60 }) {
			jdbc.update("insert into auth_rate_limits (rl_key, window_start, hits) values (?, to_timestamp(?), 100000) "
					+ "on conflict (rl_key, window_start) do update set hits = 100000", key, start);
		}
		get("/admin/me", auditor).fails(429, "RATE_LIMITED");
	}

	@Test
	void nobodyReachesAnotherPersonsBookingPaymentOrAddress() {
		quietDispatch();
		Login admin = admin();
		Login expert = onlineExpert(admin);
		Login owner = customer();
		topUp(owner, 1000);
		String booking = instantBooking(owner, expert);
		payByWallet(owner, booking).ok();
		String offer = get("/experts/me/offers/current", expert).at("$.data.offerId");
		String payment = jdbc.queryForObject("select id::text from payments where booking_id = ?::uuid limit 1",
				String.class, booking);
		String address = jdbc.queryForObject("select id::text from addresses where user_id = ? limit 1", String.class,
				owner.id());
		post("/safety/contacts", owner, "{\"name\":\"Uma\",\"phone\":\"9833333333\",\"relation\":\"Sister\"}").ok();
		String contact = jdbc.queryForObject("select id::text from emergency_contacts where user_id = ? limit 1",
				String.class, owner.id());

		post("/safety/bookings/" + booking + "/share", owner, null).ok();

		Login stranger = customer();
		topUp(stranger, 500);
		Login otherExpert = onlineExpert(admin);
		String wallet = "\"payment\":{\"method\":\"WALLET\"}";
		String when = Instant.now().plus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.DAYS).plus(5, ChronoUnit.HOURS)
				.toString();
		Map<String, String> bodies = Map.ofEntries(Map.entry("pay", "{\"method\":\"WALLET\"}"),
				Map.entry("cancel", "{\"reason\":\"x\"}"), Map.entry("extend", "{\"minutes\":15," + wallet + "}"),
				Map.entry("rating", "{\"stars\":4,\"extraStar\":false}"), Map.entry("favourite", "{\"value\":true}"),
				Map.entry("tip", "{\"amount\":20," + wallet + "}"), Map.entry("reschedule", "{\"startAt\":\"" + when + "\"}"),
				Map.entry("worker-no-show", "{\"resolution\":\"REFUND\"}"), Map.entry("sandbox-complete", "{\"success\":true}"),
				Map.entry("block", "{\"reason\":\"x\"}"), Map.entry("complaints", "{\"category\":\"OTHER\",\"description\":\"x\"}"),
				Map.entry("messages", "{\"body\":\"hello\"}"), Map.entry("share", "{}"), Map.entry("check-in", "{\"safe\":true}"),
				Map.entry("tasks", "{\"doneTasks\":[\"mopping\"]}"), Map.entry("start", "{\"code\":\"0000\"}"),
				Map.entry("complete", "{\"code\":\"0000\"}"), Map.entry("customer-rating", "{\"stars\":4}"),
				Map.entry("select", "{}"), Map.entry("extension", "{\"approve\":true}"),
				Map.entry(address, "{\"label\":\"Home\",\"line1\":\"1 Other Road\",\"line2\":\"Bengaluru\"}"));

		List<String> wrong = new ArrayList<>();
		for (String endpoint : mapped("/api/v1/")) {
			String[] parts = endpoint.split(" ");
			String path = parts[1];
			if (!path.contains("{") || path.startsWith("admin/")) {
				continue;
			}
			String resource;
			Login who = stranger;
			if (path.startsWith("bookings/{id}") || path.startsWith("safety/bookings/{id}")
					|| path.startsWith("chat/{bookingId}")) {
				resource = booking;
			} else if (path.startsWith("payments/{id}")) {
				resource = payment;
			} else if (path.startsWith("users/me/addresses/{id}")) {
				resource = address;
			} else if (path.startsWith("safety/contacts/{id}")) {
				resource = contact;
			} else if (path.startsWith("experts/me/jobs/{id}")) {
				resource = booking;
				who = otherExpert;
			} else if (path.startsWith("experts/me/offers/{id}")) {
				resource = offer;
				who = otherExpert;
			} else {
				continue; // its variable names a catalogue item or the caller's own record
			}
			String url = "/" + path.replaceAll("\\{[^}]+}", resource);
			String last = path.substring(path.lastIndexOf('/') + 1);
			String body = bodies.get(last.startsWith("{") ? resource : last);
			Reply reply = path.contains("photos") ? upload(url, who, PNG)
					: call(HttpMethod.valueOf(parts[0]), url, who, "GET".equals(parts[0]) ? null : body,
							"Idempotency-Key", key());
			// These two deletes only touch the caller's own rows and answer 200 otherwise; both are checked below.
			if (reply.status() != 403 && reply.status() != 404 && !endpoint.equals("DELETE safety/bookings/{id}/share")
					&& !endpoint.equals("DELETE safety/contacts/{id}")) {
				wrong.add(endpoint + " got " + reply.status() + " " + reply.body());
			}
		}
		assertThat(wrong).isEmpty();
		assertThat(jdbc.queryForObject("select count(*) from trip_shares where booking_id = ?::uuid and revoked_at is null",
				Long.class, booking)).isEqualTo(1);
		assertThat(jdbc.queryForObject("select status from bookings where id = ?::uuid", String.class, booking))
				.isEqualTo("CONFIRMED");
		assertThat(jdbc.queryForObject("select count(*) from addresses where id = ?::uuid and line1 = '12 Lake View'",
				Long.class, address)).isEqualTo(1);
		assertThat(jdbc.queryForObject("select count(*) from emergency_contacts where id = ?::uuid", Long.class, contact))
				.isEqualTo(1);
	}
}
