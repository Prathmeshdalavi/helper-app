package com.helper_backend.modules;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import com.helper_backend.IntegrationTestSupport;
import com.helper_backend.common.security.Crypto;
import com.helper_backend.modules.booking.service.BookingMaintenanceJob;

class PaymentsAndFeaturesIntegrationTest extends IntegrationTestSupport {

	private static final String SECRET = "test-only-webhook-secret-0123456789-abc";

	@Autowired
	BookingMaintenanceJob maintenance;

	@BeforeEach
	void quiet() {
		quietDispatch();
	}

	private static LocalDate today() {
		return LocalDate.now(ZoneId.of("Asia/Kolkata"));
	}

	private Reply webhook(String body, String secret) {
		String ts = String.valueOf(System.currentTimeMillis() / 1000);
		return post("/payments/webhook", null, body, "X-Timestamp", ts, "X-Signature",
				Crypto.hmacHex(secret, ts + "." + body));
	}

	@Test
	void theWebhookIsSignedCheckedAndAppliedOnce() {
		Login customer = customer();
		Reply pending = money("/wallet/topups", customer,
				"{\"amount\":100,\"payment\":{\"method\":\"UPI\",\"upiId\":\"asha@okbank\"}}").ok();
		assertThat((String) pending.at("$.data.status")).isEqualTo("PENDING");
		String ref = pending.at("$.data.providerRef");
		String event = "{\"eventId\":\"" + key() + "\",\"providerRef\":\"" + ref
				+ "\",\"status\":\"SUCCEEDED\",\"amountPaise\":10000}";

		webhook(event, "wrong-secret-wrong-secret-wrong-secret").fails(401, "UNAUTHORIZED");
		webhook("{\"eventId\":\"" + key() + "\",\"providerRef\":\"" + ref
				+ "\",\"status\":\"SUCCEEDED\",\"amountPaise\":1}", SECRET).fails(409, "CONFLICT");
		assertThat(get("/wallet", customer).number("$.data.balance")).isZero();
		webhook(event, SECRET).ok();
		webhook(event, SECRET).ok();
		assertThat(get("/wallet", customer).number("$.data.balance")).isEqualTo(100);

		money("/wallet/topups", customer, "{\"amount\":10,\"payment\":{\"method\":\"UPI\"}}")
				.fails(400, "VALIDATION_FAILED");
		money("/wallet/topups", customer, "{\"amount\":100,\"payment\":{\"method\":\"WALLET\"}}")
				.fails(400, "VALIDATION_FAILED");
	}

	@Test
	void aScheduledVisitCancelledEarlyIsRefundedInFull() {
		Login customer = customer();
		topUp(customer, 400);
		Reply availability = get("/booking/availability?date=" + today().plusDays(2), customer).ok();
		String start = availability.at("$.data.slots[0].startAt");
		assertThat(availability.number("$.data.slots[0].extra")).isEqualTo(10);

		money("/bookings", customer, "{\"kind\":\"SCHEDULED\",\"serviceTitle\":\"Cooking\",\"minutes\":60,"
				+ "\"startAt\":\"2020-01-01T07:00:00Z\"}").fails(409, "SLOT_UNAVAILABLE");
		Reply booking = money("/bookings", customer, "{\"kind\":\"SCHEDULED\",\"serviceTitle\":\"Cooking\","
				+ "\"minutes\":60,\"startAt\":\"" + start + "\"}").ok();
		assertThat(booking.number("$.data.draft.price")).isEqualTo(139); // 129 + peak surcharge
		String id = booking.at("$.data.id");
		assertThat((List<?>) get("/bookings", customer).at("$.data")).isEmpty(); // unpaid drafts are hidden
		payByWallet(customer, id).ok();

		Reply cancelled = post("/bookings/" + id + "/cancel", customer, null).ok();
		assertThat((String) cancelled.at("$.data.appStatus")).isEqualTo("cancelled");
		assertThat(cancelled.number("$.data.cancelFee")).isZero();
		assertThat(get("/wallet", customer).number("$.data.balance")).isEqualTo(400);
		assertThat((String) get("/refunds", customer).at("$.data[0].destination")).isEqualTo("WALLET");
		post("/bookings/" + id + "/cancel", customer, null).fails(409, "INVALID_STATE");
	}

	@Test
	void theSweeperClosesDraftsAndRefundsVisitsNobodyTook() {
		Login customer = customer();
		topUp(customer, 400);
		String draft = instantBooking(customer, null);
		String waiting = instantBooking(customer, null);
		payByWallet(customer, waiting).ok();
		jdbc.update("update bookings set created_at = now() - interval '2 hours' where id = ?::uuid", draft);
		jdbc.update("update bookings set start_at = now() - interval '2 hours' where id = ?::uuid", waiting);

		maintenance.run();

		assertThat((String) get("/bookings/" + draft, customer).at("$.data.status")).isEqualTo("CANCELLED");
		assertThat((String) get("/bookings/" + waiting, customer).at("$.data.status")).isEqualTo("CANCELLED");
		assertThat(get("/wallet", customer).number("$.data.balance")).isEqualTo(400);
	}

	@Test
	void customerProfileAddressesContentAndSupport() {
		Login admin = admin();
		Login customer = customer();
		Reply me = call(HttpMethod.PATCH, "/users/me", customer,
				"{\"name\":\"Asha R\",\"email\":\"asha@example.com\",\"gender\":\"Female\"}").ok();
		assertThat((String) me.at("$.data.gender")).isEqualTo("Female");

		Reply two = post("/users/me/addresses", customer,
				"{\"label\":\"Work\",\"line1\":\"Tower B\",\"line2\":\"HSR Layout, Bengaluru\"}").ok();
		assertThat((List<?>) two.at("$.data")).hasSize(2);
		List<String> ids = two.at("$.data[*].id");
		put("/users/me/addresses/" + ids.get(1) + "/select", customer, null).ok();
		call(HttpMethod.DELETE, "/users/me/addresses/" + ids.get(1), customer, null).ok();
		assertThat(call(HttpMethod.DELETE, "/users/me/addresses/" + ids.get(0), customer, null).status()).isEqualTo(409);

		assertThat((List<?>) get("/catalog/categories", customer).ok().at("$.data")).hasSize(8);
		get("/catalog/categories/cooking", customer).ok();
		assertThat((List<?>) get("/catalog/extras", customer).ok().at("$.data")).isNotEmpty();
		assertThat((List<?>) get("/support/faq", customer).ok().at("$.data")).isNotEmpty();
		get("/catalog/tasks", customer).ok();
		get("/offers", customer).ok();
		get("/booking/extend-options", customer).ok();
		get("/booking/instant/availability", customer).ok();

		Reply thread = post("/support/messages", customer, "{\"body\":\"Where is my refund?\"}").ok();
		assertThat((List<?>) thread.at("$.data")).hasSize(2);
		Reply replied = post("/admin/support/" + customer.id() + "/messages", admin, "{\"body\":\"Checking now.\"}").ok();
		assertThat((List<?>) replied.at("$.data")).hasSize(3);
		get("/admin/support/threads", admin).ok();
		get("/admin/bookings", admin).ok();
		get("/admin/bookings?status=COMPLETED", admin).ok();
	}

	@Test
	void expertShiftsShopTrainingAndBenefits() {
		Login admin = admin();
		Login expert = onlineExpert(admin);

		put("/experts/me/language", expert, "{\"language\":\"Hindi\"}").ok();
		put("/experts/me/location", expert, "{\"latitude\":12.93,\"longitude\":77.62}").ok();
		put("/experts/me/attendance/tomorrow", expert, "{\"present\":true}").ok();

		String day = today().plusDays(3).toString();
		post("/experts/me/leaves", expert, "{\"from\":\"" + day + "\",\"to\":\"" + today().plusDays(2)
				+ "\",\"reason\":\"Sick\"}").fails(400, "VALIDATION_FAILED");
		Reply leave = post("/experts/me/leaves", expert,
				"{\"from\":\"" + day + "\",\"to\":\"" + day + "\",\"reason\":\"Period leave\"}").ok();
		assertThat((Boolean) leave.at("$.data.leaves[0].approved")).isTrue();
		post("/experts/me/leaves", expert, "{\"from\":\"" + day + "\",\"to\":\"" + day + "\",\"reason\":\"Sick\"}")
				.fails(409, "CONFLICT");
		String later = today().plusDays(60).toString();
		Reply pending = post("/experts/me/leaves", expert,
				"{\"from\":\"" + later + "\",\"to\":\"" + later + "\",\"reason\":\"Family\"}").ok();
		String leaveId = pending.at("$.data.leaves[0].id");
		put("/admin/leaves/" + leaveId, admin, "{\"approved\":true}").ok();
		put("/admin/leaves/" + leaveId, admin, "{\"approved\":false}").fails(409, "INVALID_STATE");
		get("/experts/me/overtime", expert).ok();

		post("/experts/me/shop/orders", expert, "{\"itemId\":\"kit\"}").fails(409, "INSUFFICIENT_BALANCE");
		money("/admin/experts/" + expert.id() + "/earnings", admin, "{\"type\":\"INCENTIVE\",\"amount\":1000}").ok();
		post("/experts/me/shop/orders", expert, "{\"itemId\":\"tunic\"}").fails(409, "INVALID_STATE");
		post("/experts/me/shop/orders", expert, "{\"itemId\":\"kit\"}").ok();
		post("/experts/me/shop/orders", expert, "{\"itemId\":\"kit\"}").fails(409, "CONFLICT");
		assertThat(get("/experts/me/earnings", expert).number("$.data.month.productCost")).isEqualTo(70);
		money("/admin/experts/" + expert.id() + "/payouts", admin, "{\"amount\":100000}")
				.fails(409, "INSUFFICIENT_BALANCE");
		money("/admin/experts/" + expert.id() + "/payouts", admin, "{\"amount\":100}").ok();
		get("/admin/payouts", admin).ok();

		for (int i = 0; i < 5; i++) {
			post("/experts/me/courses/safety/lessons", expert, null).ok();
		}
		assertThat((Integer) get("/experts/me/courses", expert).at("$.data[0].lessonsDone")).isEqualTo(3);

		String friend = randomPhone();
		post("/experts/me/referrals", expert, "{\"name\":\"Rani\",\"phone\":\"" + friend + "\"}").ok();
		post("/experts/me/referrals", expert, "{\"name\":\"Rani\",\"phone\":\"" + friend + "\"}").fails(409, "CONFLICT");

		put("/experts/me/nominee", expert, "{\"name\":\"Ravi\",\"relation\":\"Spouse\"}").ok();
		put("/admin/experts/" + expert.id() + "/insurance", admin,
				"{\"kind\":\"HEALTH\",\"policyNo\":\"TEST-1\",\"plan\":\"Basic\",\"cover\":100000,\"validTill\":\""
						+ today().plusYears(1) + "\"}").ok();
		assertThat((String) get("/experts/me/insurance", expert).at("$.data.nominee.name")).isEqualTo("Ravi");
		put("/admin/hospitals", admin, "{\"name\":\"Test Hospital\",\"area\":\"Koramangala\",\"latitude\":12.94,"
				+ "\"longitude\":77.62}").ok();
		assertThat((List<?>) get("/experts/hospitals?q=Test", expert).ok().at("$.data")).isNotEmpty();
		assertThat((List<?>) get("/experts/hospitals?q=%25zzz", expert).ok().at("$.data")).isEmpty();
		post("/admin/announcements", admin, "{\"kind\":\"info\",\"title\":\"Hello\",\"body\":\"Test update\"}").ok();
		assertThat((List<?>) get("/experts/me/updates", expert).ok().at("$.data.stories")).hasSize(3);
		get("/experts/me/shop", expert).ok();
		get("/experts/me/shifts", expert).ok();
		get("/experts/me/rate-card", expert).ok();
		get("/experts/me/jobs/active", expert).ok();
		get("/experts/me/jobs", expert).ok();

		String sos = post("/experts/me/sos", expert, "{\"latitude\":12.93,\"longitude\":77.62}").ok().at("$.data.id");
		get("/admin/safety-events", admin).ok();
		post("/admin/safety-events/" + sos + "/resolve", admin, null).ok();
		put("/admin/experts/" + expert.id() + "/status", admin, "{\"status\":\"SUSPENDED\"}").ok();
		get("/experts/me", expert).fails(403, "FORBIDDEN");
	}
}
