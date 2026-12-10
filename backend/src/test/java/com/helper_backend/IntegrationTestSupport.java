package com.helper_backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import com.helper_backend.modules.auth.service.SmsSender;
import com.jayway.jsonpath.JsonPath;

/**
 * Base for end-to-end tests against a real PostgreSQL database whose URL contains "test".
 * SMS is captured in memory; everything else is the real application.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(IntegrationTestSupport.CaptureSms.class)
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
public abstract class IntegrationTestSupport {

	static final Map<String, String> CODES = new ConcurrentHashMap<>();
	protected static final String ADMIN_PHONE = randomPhone();
	protected static final byte[] PNG = { (byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 1, 2, 3, 4 };

	@TestConfiguration
	static class CaptureSms {
		@Bean
		@Primary
		SmsSender capture() {
			return (phone, code) -> CODES.put(phone, code);
		}
	}

	@DynamicPropertySource
	static void admin(DynamicPropertyRegistry registry) {
		registry.add("platform.admin.phones", () -> ADMIN_PHONE);
	}

	@BeforeAll
	static void onlyAgainstATestDatabase() {
		assertThat(System.getenv("TEST_DB_URL")).containsIgnoringCase("test");
	}

	@Autowired
	protected MockMvc mvc;

	@Autowired
	protected JdbcTemplate jdbc;

	/** A signed-in account. */
	protected record Login(String phone, UUID id, String access, String refresh) {
		public Login {
		}
	}

	/** Status plus parsed body. */
	protected record Reply(int status, String body) {
		public <T> T at(String path) {
			return JsonPath.read(body, path);
		}

		public double number(String path) {
			return ((Number) JsonPath.read(body, path)).doubleValue();
		}

		public Reply ok() {
			assertThat(status).as(body).isEqualTo(200);
			return this;
		}

		public Reply fails(int expected, String code) {
			assertThat(status).as(body).isEqualTo(expected);
			assertThat((String) at("$.error.code")).isEqualTo(code);
			return this;
		}
	}

	protected static String randomPhone() {
		return "9" + String.format("%09d", ThreadLocalRandom.current().nextInt(1_000_000_000));
	}

	private static String randomIp() {
		ThreadLocalRandom r = ThreadLocalRandom.current();
		return "10." + r.nextInt(256) + "." + r.nextInt(256) + "." + r.nextInt(1, 255);
	}

	protected static String key() {
		return UUID.randomUUID().toString();
	}

	protected Reply call(HttpMethod method, String path, Login who, String body, String... headers) {
		MockHttpServletRequestBuilder req = MockMvcRequestBuilders.request(method, "/api/v1" + path);
		if (body != null) {
			req.contentType(MediaType.APPLICATION_JSON).content(body);
		}
		if (who != null) {
			req.header("Authorization", "Bearer " + who.access());
		}
		for (int i = 0; i + 1 < headers.length; i += 2) {
			req.header(headers[i], headers[i + 1]);
		}
		String ip = randomIp();
		req.with(r -> {
			r.setRemoteAddr(ip);
			return r;
		});
		return run(req);
	}

	private Reply run(org.springframework.test.web.servlet.RequestBuilder req) {
		try {
			MvcResult r = mvc.perform(req).andReturn();
			return new Reply(r.getResponse().getStatus(), r.getResponse().getContentAsString());
		} catch (Exception e) {
			throw new AssertionError(e);
		}
	}

	protected Reply get(String path, Login who) {
		return call(HttpMethod.GET, path, who, null);
	}

	protected Reply post(String path, Login who, String body, String... headers) {
		return call(HttpMethod.POST, path, who, body, headers);
	}

	protected Reply put(String path, Login who, String body) {
		return call(HttpMethod.PUT, path, who, body);
	}

	protected Reply money(String path, Login who, String body) {
		return post(path, who, body, "Idempotency-Key", key());
	}

	protected Reply upload(String path, Login who, byte[] bytes) {
		return run(MockMvcRequestBuilders.multipart("/api/v1" + path)
				.file(new MockMultipartFile("file", "photo.png", "image/png", bytes))
				.header("Authorization", "Bearer " + who.access()));
	}

	protected String requestOtp(String phone) {
		post("/auth/send-otp", null, "{\"phone\":\"" + phone + "\"}").ok();
		return CODES.get("+91" + phone);
	}

	private Login signIn(String path, String phone, String extra) {
		String code = requestOtp(phone);
		Reply r = post(path, null, "{\"phone\":\"" + phone + "\",\"otp\":\"" + code + "\"" + extra + "}").ok();
		return new Login(phone, UUID.fromString(r.at("$.data.user.id")), r.at("$.data.accessToken"),
				r.at("$.data.refreshToken"));
	}

	/** A customer whose saved address is located inside a served zone, which booking requires. */
	protected Login customer() {
		return customer(",\"latitude\":19.0330,\"longitude\":73.0297");
	}

	/** An address saved before locations were asked for, or by someone who declined to share one. */
	protected Login customerWithoutLocation() {
		return customer("");
	}

	private Login customer(String location) {
		Login c = signIn("/auth/verify-otp", randomPhone(), ",\"name\":\"Asha Rao\"");
		post("/users/me/addresses", c, "{\"label\":\"Home\",\"line1\":\"12 Lake View\",\"line2\":\"Koramangala, Bengaluru\""
				+ location + "}").ok();
		return c;
	}

	protected Login newExpert() {
		return signIn("/auth/worker/verify-otp", randomPhone(), "");
	}

	private static Login adminLogin;

	/** One sign-in per run: the real OTP rate limits apply to this number too. */
	protected Login admin() {
		if (adminLogin == null) {
			adminLogin = signIn("/auth/admin/verify-otp", ADMIN_PHONE, "");
		}
		return adminLogin;
	}

	/** An expert with a profile, verified documents, and online. */
	protected Login onlineExpert(Login admin) {
		Login e = newExpert();
		put("/experts/me/profile", e,
				"{\"name\":\"Meena Devi\",\"area\":\"Koramangala\",\"skills\":[\"mopping\",\"dishes\"]}").ok();
		for (String doc : List.of("aadhaar", "photo", "police")) {
			upload("/experts/me/documents/" + doc, e, PNG).ok();
			put("/admin/kyc/" + e.id() + "/" + doc, admin, "{\"status\":\"verified\"}").ok();
		}
		put("/experts/me/availability", e, "{\"online\":true}").ok();
		return e;
	}

	protected void topUp(Login customer, int rupees) {
		Reply p = money("/wallet/topups", customer,
				"{\"amount\":" + rupees + ",\"payment\":{\"method\":\"UPI\",\"upiApp\":\"gpay\"}}").ok();
		post("/payments/" + p.<String>at("$.data.id") + "/sandbox-complete", customer, "{\"success\":true}").ok();
	}

	protected String instantBooking(Login customer, Login preferred) {
		return money("/bookings", customer, "{\"kind\":\"INSTANT\",\"serviceTitle\":\"Cleaning\",\"minutes\":60"
				+ (preferred == null ? "" : ",\"preferredExpertId\":\"" + preferred.id() + "\"") + "}").ok()
				.at("$.data.id");
	}

	protected Reply payByWallet(Login customer, String booking) {
		return money("/bookings/" + booking + "/pay", customer, "{\"method\":\"WALLET\"}");
	}

	/** Earlier runs leave waiting visits behind; close them so dispatch only sees this test's. */
	protected void quietDispatch() {
		jdbc.update("update bookings set status = 'CANCELLED' where status = 'CONFIRMED'");
		jdbc.update("update experts set online = false");
	}

	/** Runs all tasks at the same moment. */
	protected <T> List<T> together(List<Callable<T>> tasks) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
		CountDownLatch go = new CountDownLatch(1);
		try {
			List<Future<T>> futures = new ArrayList<>();
			for (Callable<T> task : tasks) {
				futures.add(pool.submit(() -> {
					go.await();
					return task.call();
				}));
			}
			go.countDown();
			List<T> out = new ArrayList<>();
			for (Future<T> f : futures) {
				out.add(f.get());
			}
			return out;
		} finally {
			pool.shutdownNow();
		}
	}
}
