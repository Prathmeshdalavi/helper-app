package com.helper_backend.modules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import com.helper_backend.IntegrationTestSupport;
import com.helper_backend.modules.visit.VisitService;

/** Tips, receipts, coupons, rescheduling, no-shows, onboarding, sharing, languages and areas. */
class VisitFeaturesIntegrationTest extends IntegrationTestSupport {

	private static final String WALLET = "{\"method\":\"WALLET\"}";

	@Autowired
	VisitService visits;

	@Test
	void aTipGoesToTheExpertOnceAndTheReceiptIsFrozen() {
		quietDispatch();
		Login admin = admin();
		Login expert = onlineExpert(admin);
		Login customer = customer();
		topUp(customer, 900);
		String id = assigned(admin, expert, customer);
		get("/bookings/" + id + "/receipt", customer).fails(409, "INVALID_STATE");
		money("/bookings/" + id + "/tip", customer, tip(50)).fails(409, "INVALID_STATE");
		finish(expert, customer, id);

		money("/bookings/" + id + "/tip", customer, tip(5)).fails(400, "VALIDATION_FAILED");
		money("/bookings/" + id + "/tip", customer, tip(50)).ok();
		money("/bookings/" + id + "/tip", customer, tip(50)).fails(409, "CONFLICT");
		assertThat(jdbc.queryForObject("select sum(amount_paise) from earning_entries where booking_id = ?::uuid "
				+ "and type = 'TIP'", Integer.class, id)).isEqualTo(5000);
		assertThat(jdbc.queryForObject("select sum(debit_paise) - sum(credit_paise) from ledger_lines", Long.class))
				.isZero();

		Reply receipt = get("/bookings/" + id + "/receipt", customer).ok();
		assertThat((Boolean) receipt.at("$.data.taxInvoice")).isFalse();
		assertThat(receipt.number("$.data.tip")).isEqualTo(50);
		assertThat((String) get("/bookings/" + id + "/receipt", customer).at("$.data.number"))
				.isEqualTo(receipt.at("$.data.number"));
		get("/bookings/" + id + "/receipt", customer()).fails(404, "NOT_FOUND");
		assertThatThrownBy(() -> jdbc.update("update receipts set snapshot = snapshot where booking_id = ?::uuid", id))
				.hasMessageContaining("append-only");
	}

	@Test
	void aCouponIsPricedByTheServerAndLimitedPerPerson() {
		Login admin = admin();
		Login customer = customer();
		String code = "T" + ThreadLocalRandom.current().nextInt(100000, 999999);
		put("/admin/coupons", admin, "{\"code\":\"" + code + "\",\"percent\":10,\"minService\":0,\"firstBookingOnly\":false,"
				+ "\"perUserLimit\":1,\"active\":true}").ok();
		String body = "{\"kind\":\"INSTANT\",\"serviceTitle\":\"Cleaning\",\"minutes\":60,\"couponCode\":\"%s\"}";
		money("/bookings", customer, body.formatted("NOSUCHCODE")).fails(400, "VALIDATION_FAILED");
		Reply booked = money("/bookings", customer, body.formatted(code.toLowerCase())).ok();
		assertThat(booked.number("$.data.bill.service")).isEqualTo(134.1);
		assertThat(booked.number("$.data.bill.original") - booked.number("$.data.bill.service")).isGreaterThan(14);
		money("/bookings", customer, body.formatted(code)).fails(400, "VALIDATION_FAILED");
	}

	@Test
	void aScheduledVisitMovesOnceToASlotOfTheSamePrice() {
		Login customer = customer();
		topUp(customer, 600);
		LocalDate day = LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(2);
		Reply slots = get("/booking/availability?date=" + day, customer).ok();
		List<String> plain = slots.at("$.data.slots[?(@.extra == 0)].startAt");
		List<String> peak = slots.at("$.data.slots[?(@.extra > 0)].startAt");
		String id = money("/bookings", customer, "{\"kind\":\"SCHEDULED\",\"serviceTitle\":\"Cleaning\",\"minutes\":60,"
				+ "\"startAt\":\"" + plain.get(0) + "\"}").ok().at("$.data.id");
		payByWallet(customer, id).ok();

		post("/bookings/" + id + "/reschedule", customer, at(peak.get(0))).fails(409, "SLOT_UNAVAILABLE");
		Reply moved = post("/bookings/" + id + "/reschedule", customer, at(plain.get(1))).ok();
		assertThat((String) moved.at("$.data.draft.start")).isEqualTo(plain.get(1));
		post("/bookings/" + id + "/reschedule", customer, at(plain.get(2))).fails(409, "INVALID_STATE");

		// Inside the half hour before the start, one reminder is stored, however often the sweep runs.
		jdbc.update("update bookings set start_at = now() + interval '20 minutes' where id = ?::uuid", id);
		visits.sweep();
		visits.sweep();
		assertThat(reminders(id)).isEqualTo(1);
	}

	@Test
	void noShowsChargeOrReplaceAsApproved() {
		quietDispatch();
		Login admin = admin();
		Login expert = onlineExpert(admin);
		Login customer = customer();
		topUp(customer, 900);

		String id = assigned(admin, expert, customer);
		post("/bookings/" + id + "/worker-no-show", customer, "{\"resolution\":\"REFUND\"}")
				.fails(409, "INVALID_STATE");
		post("/experts/me/jobs/" + id + "/arrive", expert, null).ok();
		post("/experts/me/jobs/" + id + "/customer-no-show", expert, null).fails(409, "INVALID_STATE");
		jdbc.update("update bookings set arrived_at = now() - interval '16 minutes', "
				+ "start_at = now() - interval '20 minutes' where id = ?::uuid", id);
		post("/experts/me/jobs/" + id + "/customer-no-show", expert, null).ok();
		Reply charged = get("/bookings/" + id, customer).ok();
		double total = charged.number("$.data.bill.total");
		assertThat(charged.number("$.data.cancelFee")).isBetween(total / 2 - 0.01, total / 2);

		String late = assigned(admin, expert, customer);
		jdbc.update("update bookings set assigned_at = now() - interval '1 hour' where id = ?::uuid", late);
		Reply replaced = post("/bookings/" + late + "/worker-no-show", customer, "{\"resolution\":\"REPLACE\"}").ok();
		assertThat((String) replaced.at("$.data.status")).isEqualTo("CONFIRMED");
		assertThat(get("/experts/me/offers/current", expert).ok().body()).doesNotContain(late);
		assertThat(get("/admin/bookings/" + late + "/candidates", admin).ok().body())
				.doesNotContain(expert.id().toString());
		assertThat(get("/admin/incidents", admin).ok().body()).contains("WORKER_NO_SHOW", "CUSTOMER_NO_SHOW");
	}

	@Test
	void sensitiveServicesNeedReferencesAndTraining() {
		quietDispatch();
		Login admin = admin();
		Login expert = onlineExpert(admin);
		Login customer = customer();
		topUp(customer, 600);
		String id = money("/bookings", customer, "{\"kind\":\"INSTANT\",\"serviceTitle\":\"Baby care\",\"minutes\":60}")
				.ok().at("$.data.id");
		payByWallet(customer, id).ok();
		assertThat(get("/experts/me/offers/current", expert).ok().body()).doesNotContain("offerId");

		put("/experts/me/onboarding/date-of-birth", expert, "{\"dateOfBirth\":\"2015-01-01\"}")
				.fails(400, "VALIDATION_FAILED");
		put("/admin/experts/" + expert.id() + "/onboarding", admin, "{\"approved\":true}").fails(409, "INVALID_STATE");
		for (String phone : new String[] { "9833333333", "9844444444" }) {
			post("/experts/me/onboarding/references", expert,
					"{\"name\":\"Ref\",\"phone\":\"" + phone + "\",\"relation\":\"Neighbour\"}").ok();
		}
		List<String> refs = get("/admin/experts/" + expert.id() + "/onboarding", admin).at("$.data.references[*].id");
		refs.forEach(r -> put("/admin/experts/" + expert.id() + "/references/" + r + "/verify", admin, "{}").ok());
		put("/admin/experts/" + expert.id() + "/onboarding", admin, "{\"trainingPassed\":true}").ok();
		assertThat(get("/experts/me/offers/current", expert).ok().body()).contains("offerId");
	}

	@Test
	void sharingCheckInsAndLanguages() {
		quietDispatch();
		Login admin = admin();
		Login expert = onlineExpert(admin);
		Login customer = customer();
		topUp(customer, 600);
		put("/experts/me/language", expert, "{\"language\":\"Hindi\"}").ok();
		put("/notifications/preferences", customer, "{\"language\":\"Marathi\",\"marketing\":false}").ok();
		String id = assigned(admin, expert, customer);
		assertThat(get("/notifications", expert).ok().body()).contains("यह विज़िट आपकी है।");
		assertThat(get("/notifications", customer).ok().body()).contains("तज्ज्ञाने तुमचे बुकिंग स्वीकारले आहे.");

		String token = post("/safety/bookings/" + id + "/share", customer, null).ok().at("$.data.token");
		post("/safety/bookings/" + id + "/share", customer(), null).fails(404, "NOT_FOUND");
		Reply seen = post("/shared/visit", null, "{\"token\":\"" + token + "\"}").ok();
		assertThat((String) seen.at("$.data.expert")).isEqualTo("Meena");
		assertThat(seen.body()).doesNotContain("Lake View", customer.phone(), expert.phone());
		call(HttpMethod.DELETE, "/safety/bookings/" + id + "/share", customer, null).ok();
		post("/shared/visit", null, "{\"token\":\"" + token + "\"}").fails(404, "NOT_FOUND");

		post("/safety/bookings/" + id + "/check-in", customer, "{\"safe\":false,\"note\":\"help\"}").ok();
		assertThat(get("/admin/incidents", admin).ok().body()).contains(id, "UNSAFE_CHECK_IN");

		start(expert, customer, id);
		jdbc.update("update bookings set started_at = now() - interval '3 hours' where id = ?::uuid", id);
		visits.sweep();
		assertThat(get("/admin/incidents", admin).ok().body()).contains("OVERDUE");
	}

	@Test
	void onlyTheApprovedAreasAreServedAndArrivalMustBeAtTheDoor() {
		quietDispatch();
		Login admin = admin();
		Login expert = onlineExpert(admin);
		Login customer = customer();
		topUp(customer, 600);
		post("/users/me/addresses", customer, "{\"label\":\"Pune\",\"line1\":\"Flat 1\",\"line2\":\"Kothrud, Pune\","
				+ "\"latitude\":18.5074,\"longitude\":73.8077}").ok();
		Reply outside = money("/bookings", customer,
				"{\"kind\":\"INSTANT\",\"serviceTitle\":\"Cleaning\",\"minutes\":60}");
		assertThat((String) outside.at("$.error.code")).isEqualTo("SLOT_UNAVAILABLE");
		post("/users/me/addresses", customer, "{\"label\":\"Thane\",\"line1\":\"Flat 2\",\"line2\":\"Naupada, Thane\","
				+ "\"latitude\":19.1890,\"longitude\":72.9710}").ok();
		String id = assigned(admin, expert, customer);

		put("/experts/me/location", expert, "{\"latitude\":19.2500,\"longitude\":72.9710}").ok();
		post("/experts/me/jobs/" + id + "/arrive", expert, null).fails(409, "INVALID_STATE");
		// A rough position is ignored, so the expert is still known to be far away.
		put("/experts/me/location", expert,
				"{\"latitude\":19.1890,\"longitude\":72.9710,\"accuracyMeters\":500}").ok();
		post("/experts/me/jobs/" + id + "/arrive", expert, null).fails(409, "INVALID_STATE");
		put("/experts/me/location", expert,
				"{\"latitude\":19.1891,\"longitude\":72.9710,\"accuracyMeters\":10}").ok();
		post("/experts/me/jobs/" + id + "/arrive", expert, null).ok();
	}

	private String assigned(Login admin, Login expert, Login customer) {
		String id = instantBooking(customer, null);
		payByWallet(customer, id).ok();
		post("/admin/bookings/" + id + "/assign", admin, "{\"expertId\":\"" + expert.id() + "\"}").ok();
		return id;
	}

	private void start(Login expert, Login customer, String id) {
		String code = get("/bookings/" + id, customer).at("$.data.checkInOtp");
		post("/experts/me/jobs/" + id + "/arrive", expert, null).ok();
		upload("/experts/me/jobs/" + id + "/photos/before", expert, PNG).ok();
		post("/experts/me/jobs/" + id + "/start", expert, "{\"code\":\"" + code + "\"}").ok();
	}

	private void finish(Login expert, Login customer, String id) {
		start(expert, customer, id);
		put("/experts/me/jobs/" + id + "/tasks", expert, "{\"doneTasks\":[\"mopping\",\"dusting\",\"surfaces\"]}").ok();
		upload("/experts/me/jobs/" + id + "/photos/after", expert, PNG).ok();
		post("/experts/me/jobs/" + id + "/complete", expert, "{}").ok();
	}

	private int reminders(String booking) {
		return jdbc.queryForObject("select count(*) from notifications where booking_id = ?::uuid "
				+ "and type = 'VISIT_REMINDER'", Integer.class, booking);
	}

	private static String tip(int rupees) {
		return "{\"amount\":" + rupees + ",\"payment\":" + WALLET + "}";
	}

	private static String at(String start) {
		return "{\"startAt\":\"" + start + "\"}";
	}
}
