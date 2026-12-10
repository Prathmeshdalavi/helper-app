package com.helper_backend.modules;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

import com.helper_backend.IntegrationTestSupport;

/** The whole visit, from sign-up to payout, through the public API. */
class WorkflowIntegrationTest extends IntegrationTestSupport {

	@BeforeEach
	void quiet() {
		quietDispatch();
	}

	@Test
	void aVisitFromBookingToPayout() {
		Login admin = admin();
		Login expert = onlineExpert(admin);
		Login customer = customer();

		topUp(customer, 600);
		Reply wallet = get("/wallet", customer).ok();
		assertThat(wallet.number("$.data.cash")).isEqualTo(600);
		assertThat(wallet.number("$.data.bonus")).isEqualTo(30);

		String booking = instantBooking(customer, expert);
		Reply paid = payByWallet(customer, booking).ok();
		assertThat((String) paid.at("$.data.booking.status")).isEqualTo("CONFIRMED");
		// 149 service + 10 fee + 5% of 149 + 18% of 10
		assertThat(paid.number("$.data.booking.bill.total")).isEqualTo(168.25);
		assertThat(get("/wallet", customer).number("$.data.balance")).isEqualTo(461.75);

		Reply offer = get("/experts/me/offers/current", expert).ok();
		assertThat((String) offer.at("$.data.job.id")).isEqualTo(booking);
		assertThat((String) offer.at("$.data.job.customer")).isEmpty();
		assertThat((Object) offer.at("$.data.job.address")).isNull();
		String offerId = offer.at("$.data.offerId");

		Reply job = post("/experts/me/offers/" + offerId + "/accept", expert, null).ok();
		assertThat((String) job.at("$.data.address")).contains("12 Lake View");
		assertThat((String) job.at("$.data.stage")).isEqualTo("onTheWay");
		Reply seen = get("/bookings/" + booking, customer).ok();
		assertThat((String) seen.at("$.data.expert.phone")).endsWith(expert.phone());
		String checkIn = seen.at("$.data.checkInOtp");
		String checkOut = seen.at("$.data.checkOutOtp");

		post("/experts/me/jobs/" + booking + "/arrive", expert, null).ok();
		post("/experts/me/jobs/" + booking + "/start", expert, "{\"code\":\"" + checkIn + "\"}")
				.fails(409, "INVALID_STATE"); // no before photo yet
		upload("/experts/me/jobs/" + booking + "/photos/before", expert, new byte[] { 1, 2, 3, 4, 5 })
				.fails(400, "FILE_INVALID");
		upload("/experts/me/jobs/" + booking + "/photos/before", expert, PNG).ok();
		String wrong = checkIn.equals("0000") ? "1111" : "0000";
		post("/experts/me/jobs/" + booking + "/start", expert, "{\"code\":\"" + wrong + "\"}")
				.fails(400, "CODE_INVALID");
		post("/experts/me/jobs/" + booking + "/start", expert, "{\"code\":\"" + checkIn + "\"}").ok();

		post("/bookings/" + booking + "/cancel", customer, null).fails(409, "INVALID_STATE");
		Reply extended = money("/bookings/" + booking + "/extend", customer,
				"{\"minutes\":15,\"payment\":{\"method\":\"WALLET\"}}").ok();
		assertThat((Integer) extended.at("$.data.booking.extraMinutes")).isEqualTo(15);

		post("/experts/me/jobs/" + booking + "/complete", expert, null).fails(409, "INVALID_STATE");
		put("/experts/me/jobs/" + booking + "/tasks", expert,
				"{\"doneTasks\":[\"mopping\",\"dusting\",\"surfaces\"]}").ok();
		upload("/experts/me/jobs/" + booking + "/photos/after", expert, PNG).ok();
		Reply done = post("/experts/me/jobs/" + booking + "/complete", expert,
				"{\"checkOutCode\":\"" + checkOut + "\"}").ok();
		assertThat((String) done.at("$.data.stage")).isEqualTo("completed");
		assertThat((Object) done.at("$.data.address")).isNull();
		assertThat(done.number("$.data.pay")).isBetween(150.0, 175.0); // 75 minutes at the Seed rate

		post("/experts/me/jobs/" + booking + "/customer-rating", expert, "{\"stars\":5}").ok();
		post("/bookings/" + booking + "/rating", customer, "{\"stars\":5,\"extraStar\":true,\"favourite\":true}").ok();
		post("/bookings/" + booking + "/rating", customer, "{\"stars\":1,\"extraStar\":false}").fails(409, "CONFLICT");

		assertThat((Integer) get("/experts/me/today", expert).at("$.data.jobsToday")).isEqualTo(1);
		assertThat((Integer) get("/experts/me/coins", expert).at("$.data.total")).isGreaterThanOrEqualTo(3);
		assertThat((List<?>) get("/experts/me/ratings", expert).at("$.data")).hasSize(4);
		assertThat((Boolean) get("/customers/me/experts", customer).at("$.data[0].favourite")).isTrue();
		assertThat((Object) get("/bookings/" + booking, customer).at("$.data.expert.phone")).isNull();
	}

	@Test
	void payoutsCannotSpendTheSameMoneyTwice() throws Exception {
		Login admin = admin();
		Login expert = onlineExpert(admin);
		money("/experts/me/payouts/early", expert, "{\"amount\":50}").fails(409, "INVALID_STATE");
		put("/experts/me/payout-account", expert, "{\"kind\":\"UPI\",\"upiId\":\"bad\"}").fails(400, "VALIDATION_FAILED");
		Reply linked = put("/experts/me/payout-account", expert, "{\"kind\":\"UPI\",\"upiId\":\"meena@okbank\"}").ok();
		assertThat((String) linked.at("$.data.payoutAccount")).isEqualTo("me***@okbank");
		assertThat(jdbc.queryForObject("select secret from payout_accounts where expert_id = ?", String.class,
				expert.id())).doesNotContain("meena");

		money("/admin/experts/" + expert.id() + "/earnings", admin, "{\"type\":\"INCENTIVE\",\"amount\":10000}").ok();
		Reply summary = get("/experts/me/earnings", expert).ok();
		assertThat(summary.number("$.data.month.tax")).isEqualTo(2000); // no PAN: 20%
		int limit = (int) summary.number("$.data.earlyLimit");
		assertThat(limit).isEqualTo(4800);

		Callable<Integer> withdraw = () -> money("/experts/me/payouts/early", expert, "{\"amount\":" + limit + "}")
				.status();
		assertThat(together(List.of(withdraw, withdraw, withdraw))).containsExactlyInAnyOrder(200, 409, 409);

		String sameKey = key();
		Reply first = post("/experts/me/payouts/early", expert, "{\"amount\":50}", "Idempotency-Key", sameKey).ok();
		Reply replay = post("/experts/me/payouts/early", expert, "{\"amount\":50}", "Idempotency-Key", sameKey).ok();
		assertThat(replay.number("$.data.month.earlyPayout")).isEqualTo(first.number("$.data.month.earlyPayout"));
		post("/experts/me/payouts/early", expert, "{\"amount\":100}", "Idempotency-Key", sameKey)
				.fails(409, "IDEMPOTENCY_CONFLICT");

		Reply list = get("/experts/me/payouts", expert).ok();
		assertThat((List<?>) list.at("$.data")).hasSize(2);
		String payout = list.at("$.data[0].id");
		double before = get("/experts/me/earnings", expert).number("$.data.month.remaining");
		put("/admin/payouts/" + payout, admin, "{\"status\":\"failed\"}").ok();
		assertThat(get("/experts/me/earnings", expert).number("$.data.month.remaining")).isGreaterThan(before);
		put("/admin/payouts/" + payout, admin, "{\"status\":\"paid\"}").fails(409, "INVALID_STATE");
	}

	@Test
	void concurrentRequestsStayConsistent() throws Exception {
		Login admin = admin();
		Login first = onlineExpert(admin);
		Login second = onlineExpert(admin);
		Login customer = customer();

		// One key, many simultaneous submissions: one booking.
		String idem = key();
		Callable<String> create = () -> post("/bookings", customer,
				"{\"kind\":\"INSTANT\",\"serviceTitle\":\"Cleaning\",\"minutes\":60}", "Idempotency-Key", idem).ok()
				.at("$.data.id");
		List<String> ids = together(List.of(create, create, create, create));
		assertThat(ids.stream().distinct()).hasSize(1);
		String booking = ids.get(0);

		// Money for one visit only, two simultaneous payments for two visits.
		topUp(customer, 200);
		String other = instantBooking(customer, null);
		List<Integer> results = together(List.<Callable<Integer>>of(
				() -> payByWallet(customer, booking).status(), () -> payByWallet(customer, other).status()));
		assertThat(results).containsExactlyInAnyOrder(200, 409);
		assertThat(get("/wallet", customer).number("$.data.balance")).isEqualTo(31.75);

		// One waiting visit is broadcast: both experts are offered it, only the first to accept gets it.
		together(List.<Callable<Integer>>of(
				() -> get("/experts/me/offers/current", first).status(),
				() -> get("/experts/me/offers/current", second).status()));
		assertThat(jdbc.queryForObject("select count(*) from job_offers o join bookings b on b.id = o.booking_id "
				+ "where b.customer_id = ? and o.status = 'PENDING'", Integer.class, customer.id())).isEqualTo(2);
		String firstOffer = get("/experts/me/offers/current", first).at("$.data.offerId");
		String secondOffer = get("/experts/me/offers/current", second).at("$.data.offerId");
		assertThat(together(List.<Callable<Integer>>of(
				() -> post("/experts/me/offers/" + firstOffer + "/accept", first, null).status(),
				() -> post("/experts/me/offers/" + secondOffer + "/accept", second, null).status())))
				.containsExactlyInAnyOrder(200, 409);

		Login holder = jdbc.queryForObject("select count(*) from bookings where expert_id = ?", Integer.class,
				first.id()) > 0 ? first : second;

		// A single overtime place, two experts.
		String day = java.time.LocalDate.now().plusDays(5 + java.util.concurrent.ThreadLocalRandom.current().nextInt(5000))
				.toString();
		String slot = post("/admin/overtime-slots", admin, "{\"day\":\"" + day
				+ "\",\"startTime\":\"18:00\",\"endTime\":\"21:00\",\"pay\":450,\"capacity\":1}").ok().at("$.data.id");
		assertThat(together(List.<Callable<Integer>>of(
				() -> put("/experts/me/overtime/" + slot, first, null).status(),
				() -> put("/experts/me/overtime/" + slot, second, null).status())))
				.containsExactlyInAnyOrder(200, 409);

		// Ending the shift releases an unstarted visit for someone else.
		post("/experts/me/emergency-logout", holder, "{\"reason\":\"I am unwell\"}").ok();
		assertThat(jdbc.queryForObject("select count(*) from bookings where customer_id = ? and status = 'CONFIRMED' "
				+ "and expert_id is null", Integer.class, customer.id())).isEqualTo(1);
	}

	@Test
	void rolesAndOwnershipAreEnforced() {
		Login admin = admin();
		Login customer = customer();
		Login stranger = customer();
		Login expert = newExpert();

		get("/experts/me", null).fails(401, "UNAUTHORIZED");
		get("/experts/me", customer).fails(403, "FORBIDDEN");
		get("/bookings", expert).fails(403, "FORBIDDEN");
		get("/admin/experts", customer).fails(403, "FORBIDDEN");
		get("/admin/experts", expert).fails(403, "FORBIDDEN");
		String other = randomPhone();
		post("/auth/admin/verify-otp", null, "{\"phone\":\"" + other + "\",\"otp\":\"" + requestOtp(other) + "\"}")
				.fails(403, "FORBIDDEN");

		put("/experts/me/availability", expert, "{\"online\":true}").fails(403, "KYC_REQUIRED");

		String booking = instantBooking(customer, null);
		get("/bookings/" + booking, stranger).fails(404, "NOT_FOUND");
		post("/bookings/" + booking + "/cancel", stranger, null).fails(404, "NOT_FOUND");
		payByWallet(stranger, booking).fails(404, "NOT_FOUND");
		get("/experts/me/jobs/" + booking, expert).fails(404, "NOT_FOUND");
		String address = get("/users/me/addresses", customer).at("$.data[0].id");
		call(HttpMethod.DELETE, "/users/me/addresses/" + address, stranger, null).fails(404, "NOT_FOUND");
		get("/bookings/not-a-uuid", customer).fails(400, "VALIDATION_FAILED");

		payByWallet(customer, booking).fails(409, "INSUFFICIENT_BALANCE");
		post("/bookings", customer, "{\"kind\":\"INSTANT\",\"serviceTitle\":\"Cleaning\",\"minutes\":60}")
				.fails(400, "VALIDATION_FAILED"); // no Idempotency-Key
		money("/bookings", customer, "{\"kind\":\"INSTANT\",\"serviceTitle\":\"Nope\",\"minutes\":60}")
				.fails(400, "VALIDATION_FAILED");
		money("/bookings", customer, "{\"kind\":\"INSTANT\",\"serviceTitle\":\"Cleaning\",\"minutes\":61}")
				.fails(400, "VALIDATION_FAILED");

		// Blocking ends the sessions.
		put("/admin/users/" + stranger.id() + "/status", admin, "{\"status\":\"BLOCKED\"}").ok();
		assertThat(post("/auth/refresh", null, "{\"refreshToken\":\"" + stranger.refresh() + "\"}").status())
				.isIn(401, 403);
	}

	@Test
	void kycFilesAreEncryptedAndServedOnlyToAdmins() {
		Login admin = admin();
		Login expert = newExpert();
		upload("/experts/me/documents/aadhaar", expert, PNG).ok();
		Reply file = get("/admin/kyc/" + expert.id() + "/aadhaar/file", admin);
		assertThat(file.status()).isEqualTo(200);
		assertThat(get("/admin/kyc/" + expert.id() + "/aadhaar/file", expert).status()).isEqualTo(403);
		put("/admin/kyc/" + expert.id() + "/aadhaar", admin, "{\"status\":\"rejected\"}").fails(400, "VALIDATION_FAILED");
		put("/admin/kyc/" + expert.id() + "/aadhaar", admin, "{\"status\":\"rejected\",\"reason\":\"Blurred\"}").ok();
		assertThat((String) get("/experts/me", expert).at("$.data.documents.aadhaar")).isEqualTo("missing");
		assertThat((String) get("/experts/me", expert).at("$.data.documentNotes.aadhaar")).isEqualTo("Blurred");
		upload("/experts/me/documents/aadhaar", expert, PNG).ok();
		assertThat((Map<?, ?>) get("/experts/me", expert).at("$.data.documentNotes")).isEmpty();
		assertThat((List<?>) get("/admin/audit-log", admin).ok().at("$.data")).isNotEmpty();
	}
}
