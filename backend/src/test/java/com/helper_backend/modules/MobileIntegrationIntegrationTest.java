package com.helper_backend.modules;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import com.helper_backend.IntegrationTestSupport;
import com.helper_backend.modules.booking.service.ScheduleRules;
import com.helper_backend.modules.configuration.ConfigurationService;
import com.helper_backend.modules.configuration.ConfigurationService.Target;

/** What the mobile apps need from the server: a price preview, and the work of the operations desk. */
class MobileIntegrationIntegrationTest extends IntegrationTestSupport {

	@Autowired
	private ScheduleRules schedule;
	@Autowired
	private ConfigurationService config;

	private final List<String> changed = new ArrayList<>();
	private UUID maker;
	private UUID checker;

	@AfterEach
	void removeOverrides() {
		changed.forEach(key -> apply(key, null));
		changed.clear();
	}

	private static final String INSTANT = "{\"kind\":\"INSTANT\",\"serviceTitle\":\"Cleaning\",\"minutes\":60}";

	@Test
	void theQuoteIsTheBillTheBookingGetsAndCreatesNothing() {
		Login customer = customer();
		long before = count("select count(*) from bookings where customer_id = ?", customer);
		Reply quote = post("/bookings/quote", customer, INSTANT).ok();
		assertThat(count("select count(*) from bookings where customer_id = ?", customer)).isEqualTo(before);

		Reply booked = money("/bookings", customer, INSTANT).ok();
		for (String part : List.of("service", "platformFee", "tax", "total")) {
			assertThat(quote.number("$.data.bill." + part)).as(part).isEqualTo(booked.number("$.data.bill." + part));
		}
		assertThat(quote.number("$.data.terms.maxExtraMinutes"))
				.isEqualTo(booked.number("$.data.terms.maxExtraMinutes"));
	}

	@Test
	void theQuoteIsRefusedForTheSameReasonsAsTheBooking() {
		Login customer = customer();
		post("/bookings/quote", customer, INSTANT.replace("Cleaning", "Rocket repair")).fails(400, "VALIDATION_FAILED");
		post("/bookings/quote", customer, INSTANT.replace("60}", "60,\"couponCode\":\"NOPE\"}"))
				.fails(400, "VALIDATION_FAILED");
		assertThat(post("/bookings/quote", null, INSTANT).status()).isEqualTo(401);
		assertThat(post("/bookings/quote", newExpert(), INSTANT).status()).isEqualTo(403);
	}

	@Test
	void theAppsReadBookingRulesWithoutSigningInAndNoInternalFigures() {
		Reply config = get("/app/config", null).ok();
		assertThat((Boolean) config.at("$.data.newBookingsEnabled")).isTrue();
		assertThat(config.number("$.data.tips.min")).isPositive();
		assertThat(config.body()).doesNotContain("commission", "tds", "payout", "gateway");
	}

	@Test
	void operationsCanGiveAnAssignedVisitToSomeoneElseOrBackToTheQueue() {
		quietDispatch();
		Login admin = admin();
		Login first = onlineExpert(admin);
		Login customer = customer();
		topUp(customer, 1000);
		String booking = money("/bookings", customer, INSTANT).ok().at("$.data.id");
		payByWallet(customer, booking).ok();
		accept(first);
		String oldCode = get("/bookings/" + booking, customer).at("$.data.checkInOtp");
		double total = get("/bookings/" + booking, customer).number("$.data.bill.total");
		Login second = onlineExpert(admin);
		String path = "/admin/bookings/" + booking + "/reassign";

		post(path, admin, "{\"expertId\":\"" + first.id() + "\",\"reason\":\"same\"}").fails(409, "INVALID_STATE");
		assertThat(post(path, customer, "{\"reason\":\"x\"}").status()).isEqualTo(403);
		post(path, admin, "{\"expertId\":\"" + second.id() + "\",\"reason\":\"Helper is unwell\"}").ok();

		assertThat(get("/experts/me/jobs/active", first).ok().body()).doesNotContain(booking);
		assertThat((String) get("/experts/me/jobs/active", second).ok().at("$.data.id")).isEqualTo(booking);
		assertThat(get("/bookings/" + booking, customer).number("$.data.bill.total")).isEqualTo(total);
		assertThat(count("select count(*) from notifications where user_id = ? and type = 'JOB_REMOVED'", first))
				.isEqualTo(1);

		post(path, admin, "{\"reason\":\"Customer asked\"}").ok();
		assertThat((String) get("/bookings/" + booking, customer).at("$.data.status")).isEqualTo("CONFIRMED");
		// Neither of the two who had it is offered it again.
		assertThat(get("/experts/me/offers/current", first).ok().body()).doesNotContain(booking);
		assertThat(get("/experts/me/offers/current", second).ok().body()).doesNotContain(booking);
		// The expert taken off cannot start it with the code they may have been told.
		assertThat((String) get("/bookings/" + booking, customer).at("$.data.checkInOtp")).hasSameSizeAs(oldCode);
		assertThat(post("/experts/me/jobs/" + booking + "/start", first, "{\"code\":\"" + oldCode + "\"}").status())
				.isEqualTo(404);
	}

	@Test
	void operationsCanMoveAScheduledVisitWithoutUsingTheCustomersAllowance() {
		Login admin = admin();
		Login customer = customer();
		topUp(customer, 1000);
		String booking = money("/bookings", customer, "{\"kind\":\"SCHEDULED\",\"serviceTitle\":\"Cleaning\","
				+ "\"minutes\":60,\"startAt\":\"" + slot(2) + "\"}").ok().at("$.data.id");
		payByWallet(customer, booking).ok();
		String path = "/admin/bookings/" + booking + "/reschedule";

		post(path, admin, "{\"startAt\":\"" + slot(3) + "\",\"reason\":\"Called us\"}").ok();
		Reply after = get("/bookings/" + booking, customer).ok();
		assertThat(Instant.parse(after.at("$.data.draft.start"))).isEqualTo(slot(3));
		assertThat(after.number("$.data.terms.reschedulesUsed")).isZero();
		post(path, admin, "{\"startAt\":\"" + slot(-1) + "\",\"reason\":\"x\"}").fails(409, "SLOT_UNAVAILABLE");
		post(path, admin, "{\"startAt\":\"" + slot(3) + "\",\"reason\":\" \"}").fails(400, "VALIDATION_FAILED");
	}

	@Test
	void emergencyContactsAreShownOnlyWhileThatPersonsAlertIsOpenAndEveryLookIsRecorded() {
		Login admin = admin();
		Login expert = onlineExpert(admin);
		post("/safety/contacts", expert, "{\"name\":\"Sunita\",\"phone\":\"9811111111\",\"relation\":\"Sister\"}").ok();
		Reply sos = post("/experts/me/sos", expert, "{}").ok();
		assertThat((String) sos.at("$.data.alertDelivery")).isEqualTo("NOT_CONFIGURED");
		String event = sos.at("$.data.id");
		String path = "/admin/safety-events/" + event;

		assertThat(get(path + "/emergency-contacts", expert).status()).isEqualTo(403);
		Reply contacts = get(path + "/emergency-contacts", admin).ok();
		assertThat((List<String>) contacts.at("$.data.contacts[*].phone")).containsExactly("9811111111");
		assertThat((String) contacts.at("$.data.subject")).isEqualTo("expert");
		assertThat(jdbc.queryForObject("select count(*) from audit_log where action = 'EMERGENCY_CONTACTS_VIEWED' "
				+ "and entity_id = ?", Long.class, event)).isEqualTo(1);

		post(path + "/acknowledge", admin, null).ok();
		post(path + "/acknowledge", admin, null).fails(404, "NOT_FOUND");
		post(path + "/escalate", admin, "{\"note\":\"Rang the area lead\"}").ok();
		assertThat(get("/admin/safety-events", admin).ok().body()).contains("Rang the area lead");

		post(path + "/resolve", admin, null).ok();
		get(path + "/emergency-contacts", admin).fails(404, "NOT_FOUND");
		post(path + "/escalate", admin, "{\"note\":\"late\"}").fails(404, "NOT_FOUND");
	}

	@Test
	void theWorkerPageShowsSkillsRatingAndBankStatusButNoAccountNumber() {
		Login admin = admin();
		Login expert = onlineExpert(admin);
		Reply before = get("/admin/experts/" + expert.id(), admin).ok();
		assertThat((List<String>) before.at("$.data.skills")).containsExactly("dishes", "mopping");
		assertThat(before.number("$.data.rating.count")).isZero();
		assertThat((Object) before.at("$.data.payoutAccount")).isNull();

		put("/experts/me/payout-account", expert, "{\"kind\":\"UPI\",\"upiId\":\"meena@okbank\"}").ok();
		Reply after = get("/admin/experts/" + expert.id(), admin).ok();
		assertThat((String) after.at("$.data.payoutAccount.verificationStatus")).isEqualTo("PENDING");
		assertThat(after.body()).doesNotContain("meena@okbank", "masked", "secret");
	}

	@Test
	void maintenanceStopsNewWorkButNotAVisitAlreadyBooked() {
		quietDispatch();
		Login admin = admin();
		Login expert = onlineExpert(admin);
		Login customer = customer();
		topUp(customer, 1000);
		String booking = money("/bookings", customer, INSTANT).ok().at("$.data.id");
		payByWallet(customer, booking).ok();
		accept(expert);
		Login other = onlineExpert(admin);
		put("/experts/me/availability", other, "{\"online\":false}").ok();
		assertThat((Boolean) get("/app/config", null).at("$.data.maintenance")).isFalse();

		set("app.maintenance-mode", "true");
		assertThat((Boolean) get("/app/config", null).at("$.data.maintenance")).isTrue();
		money("/bookings", customer, INSTANT).fails(409, "SLOT_UNAVAILABLE");
		put("/experts/me/availability", other, "{\"online\":true}").fails(409, "INVALID_STATE");
		String phone = randomPhone();
		post("/auth/verify-otp", null, "{\"phone\":\"" + phone + "\",\"otp\":\"" + requestOtp(phone)
				+ "\",\"name\":\"New Person\"}").fails(403, "FORBIDDEN");
		// The visit under way carries on, and help can still be asked for.
		String code = get("/bookings/" + booking, customer).ok().at("$.data.checkInOtp");
		post("/experts/me/jobs/" + booking + "/arrive", expert, null).ok();
		upload("/experts/me/jobs/" + booking + "/photos/before", expert, PNG).ok();
		post("/experts/me/jobs/" + booking + "/start", expert, "{\"code\":\"" + code + "\"}").ok();
		post("/safety/bookings/" + booking + "/check-in", expert, "{\"safe\":true}").ok();
	}

	@Test
	void featureFlagsSwitchOptionalFeaturesOnTheServerToo() {
		quietDispatch();
		Login expert = onlineExpert(admin());
		Login customer = customer();
		topUp(customer, 1000);
		String booking = money("/bookings", customer, INSTANT).ok().at("$.data.id");
		payByWallet(customer, booking).ok();
		accept(expert);
		String chat = "/chat/" + booking + "/messages";
		String share = "/safety/bookings/" + booking + "/share";
		assertThat((Object) get("/app/config", null).at("$.data.safetyCheckInMinutes")).isNull();
		post(chat, customer, "{\"body\":\"Ring the bell\"}").ok();
		post(share, customer, null).ok();

		set("app.feature-flags", "chat=off,visit-sharing=off,safety-check-prompts=on");
		set("safety.check-in-interval-minutes", "45");
		post(chat, customer, "{\"body\":\"Still there?\"}").fails(409, "INVALID_STATE");
		post(share, customer, null).fails(409, "INVALID_STATE");
		assertThat(get("/app/config", null).number("$.data.safetyCheckInMinutes")).isEqualTo(45);
		// Messages already sent stay readable.
		assertThat(get(chat, expert).ok().body()).contains("Ring the bell");
	}

	@Test
	void anOfferIsShownOnlyWhileItIsMarkedForTheAppAndCanBeUsed() {
		Login admin = admin();
		Login customer = customer();
		String code = "OFFER" + randomPhone().substring(4);
		String coupon = "{\"code\":\"" + code + "\",\"percent\":10,\"maxDiscount\":50,\"minService\":0,"
				+ "\"firstBookingOnly\":false,\"perUserLimit\":1,\"active\":true";
		put("/admin/coupons", admin, coupon + "}").ok();
		assertThat(get("/offers", customer).ok().body()).as("not marked for the app").doesNotContain(code);

		put("/admin/coupons", admin, coupon + ",\"advertised\":true}").ok();
		Reply offers = get("/offers", customer).ok();
		assertThat(offers.body()).contains(code, "10% off");
		// The old seeded claims are never served, whatever the old table says.
		assertThat(offers.body()).doesNotContain("FIRST20", "HABIT3", "WEEKDAY");
		// Saving without the field leaves it as it was.
		put("/admin/coupons", admin, coupon + "}").ok();
		assertThat(get("/offers", customer).ok().body()).contains(code);

		jdbc.update("update coupons set ends_at = now() - interval '1 minute' where code = ?", code);
		assertThat(get("/offers", customer).ok().body()).as("expired").doesNotContain(code);
		put("/admin/coupons", admin, coupon.replace("true", "false") + "}").ok();
		assertThat(get("/offers", customer).ok().body()).as("switched off").doesNotContain(code);
		assertThat(get("/offers", null).status()).isEqualTo(401);
	}

	@Test
	void aPersonCanSeeAndUndoTheirOwnBlocksAndSeeWhatTheyAccepted() {
		quietDispatch();
		Login expert = onlineExpert(admin());
		Login customer = customer();
		topUp(customer, 1000);
		String booking = money("/bookings", customer, INSTANT).ok().at("$.data.id");
		payByWallet(customer, booking).ok();
		accept(expert);
		post("/safety/bookings/" + booking + "/block", customer, "{\"reason\":\"Rude\"}").ok();

		Reply blocks = get("/safety/blocks", customer).ok();
		assertThat((String) blocks.at("$.data[0].name")).isEqualTo("Meena");
		assertThat(blocks.body()).doesNotContain(expert.phone(), "Rude");
		assertThat((List<?>) get("/safety/blocks", expert).ok().at("$.data")).isEmpty();
		// Someone else cannot undo it.
		call(HttpMethod.DELETE, "/safety/blocks/" + expert.id(), customer(), null).ok();
		assertThat((List<?>) get("/safety/blocks", customer).ok().at("$.data")).hasSize(1);
		call(HttpMethod.DELETE, "/safety/blocks/" + expert.id(), customer, null).ok();
		assertThat((List<?>) get("/safety/blocks", customer).ok().at("$.data")).isEmpty();

		post("/safety/consents", customer, "{\"document\":\"terms\",\"version\":\"7\"}").ok();
		assertThat((List<Map<String, Object>>) get("/safety/consents", customer).ok().at("$.data"))
				.containsExactly(Map.of("document", "terms", "version", "7"));
		assertThat((List<?>) get("/safety/consents", expert).ok().at("$.data")).isEmpty();
	}

	private void set(String key, String value) {
		apply(key, value);
		changed.add(key);
	}

	private void apply(String key, String value) {
		if (maker == null) {
			maker = newAdmin();
			checker = newAdmin();
		}
		UUID id = config.draft(maker, key, Target.GLOBAL, value, null, "mobile test");
		config.submit(maker, id);
		config.approve(checker, id, null, true);
	}

	private UUID newAdmin() {
		return jdbc.queryForObject("insert into users (id, phone_e164, full_name, role) values (gen_random_uuid(), ?, "
				+ "'Config admin', 'ADMIN') returning id", UUID.class, "+91" + randomPhone());
	}

	private void accept(Login expert) {
		String offer = get("/experts/me/offers/current", expert).ok().at("$.data.offerId");
		post("/experts/me/offers/" + offer + "/accept", expert, null).ok();
	}

	private Instant slot(int daysAhead) {
		LocalDate day = schedule.today().plusDays(daysAhead);
		return day.atTime(11, 0).atZone(schedule.zone()).toInstant().truncatedTo(ChronoUnit.SECONDS);
	}

	private long count(String sql, Login who) {
		return jdbc.queryForObject(sql, Long.class, who.id());
	}
}
