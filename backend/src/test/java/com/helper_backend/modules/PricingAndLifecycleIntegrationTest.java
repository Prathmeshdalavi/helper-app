package com.helper_backend.modules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.helper_backend.IntegrationTestSupport;
import com.helper_backend.modules.configuration.ConfigurationService;
import com.helper_backend.modules.configuration.ConfigurationService.Target;
import com.helper_backend.modules.configuration.SettingCatalog.TaxMode;
import com.helper_backend.modules.pricing.PricingEngine;

/** One price, everywhere: the preview, the bill, the expert's pay and the ledger must agree to the paisa. */
class PricingAndLifecycleIntegrationTest extends IntegrationTestSupport {

	private static final int[] AMOUNTS = { 99_00, 100_00, 129_00, 149_00, 500_00, 1000_00 };

	@Autowired
	private ConfigurationService config;

	private final List<String> changed = new ArrayList<>();
	private UUID maker;
	private UUID checker;

	@AfterEach
	void removeOverrides() {
		for (int i = changed.size() - 1; i >= 0; i--) {
			apply(changed.get(i), null);
		}
		changed.clear();
	}

	// ---------------------------------------------------------------- arithmetic

	@Test
	void everyBillAddsUpToThePaisaAtTheBoundariesToo() {
		long[] lists = { 100, 101, 9_900, 10_000, 12_900, 14_900, 14_949, 14_950, 50_000, 100_000, 10_000_000 };
		for (long list : lists) {
			for (int tax : new int[] { 0, 1, 500, 1800, 2800 }) {
				for (long discount : new long[] { 0, 1, list / 3 }) {
					var added = PricingEngine.quote(list, list, discount, 1000, 2000, tax, tax, TaxMode.EXCLUSIVE);
					assertThat(added.totalPaise()).isEqualTo(added.servicePaise() + added.platformFeePaise()
							+ added.travelPaise() + added.taxPaise());
					assertThat(added.servicePaise()).isEqualTo(list - discount);
					// Half up on the whole bill, never on each line separately.
					assertThat(added.taxPaise()).isEqualTo(Math.round((list - discount + 2000 + 1000) * tax / 10_000.0));
					if (list - discount > 3000) {
						var inside = PricingEngine.quote(list, list, discount, 1000, 2000, tax, tax, TaxMode.INCLUSIVE);
						assertThat(inside.totalPaise()).as("an inclusive price is what the customer pays")
								.isEqualTo(list - discount + 2000);
						assertThat(inside.totalPaise()).isEqualTo(inside.servicePaise() + inside.platformFeePaise()
								+ inside.travelPaise() + inside.taxPaise());
					}
				}
			}
			for (int bp : new int[] { 0, 1, 2000, 9999, 10_000 }) {
				long share = PricingEngine.share(list, bp);
				assertThat(share).isBetween(0L, list).isEqualTo(PricingEngine.share(list, bp));
			}
		}
		assertThatThrownBy(() -> PricingEngine.quote(100, 100, 100, 0, 0, 0, 0, TaxMode.EXCLUSIVE))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> PricingEngine.quote(0, 0, 0, 0, 0, 0, 0, TaxMode.EXCLUSIVE))
				.isInstanceOf(IllegalArgumentException.class);
	}

	// ---------------------------------------------------------------- one price everywhere

	@Test
	void previewBillPayAndLedgerAgreeForEveryAmountWithTheShippedPayModel() {
		agree("LEVEL_RATE", null);
	}

	@Test
	void previewBillPayAndLedgerAgreeForEveryAmountWithCommissionAndACoupon() {
		set("pay.model", "PLATFORM_PERCENT");
		set("pay.platform-commission-bp", "2000");
		set("pricing.gateway-expense-bp", "200");
		String code = "S6" + key().substring(0, 8).toUpperCase().replace("-", "");
		put("/admin/coupons", admin(), "{\"code\":\"" + code + "\",\"percent\":10,\"minService\":0,"
				+ "\"firstBookingOnly\":false,\"perUserLimit\":10,\"active\":true}").ok();
		agree("PLATFORM_PERCENT", code);
	}

	private void agree(String model, String coupon) {
		quietDispatch();
		Login admin = admin();
		Login expert = onlineExpert(admin);
		Login customer = customer();
		topUp(customer, 10_000);
		for (int amount : AMOUNTS) {
			set("pricing.instant-option-prices", "60:" + amount);
			int discount = coupon == null ? 0 : amount / 10;
			Reply preview = post("/admin/pricing/preview", admin, "{\"serviceTitle\":\"Cleaning\",\"kind\":\"INSTANT\","
					+ "\"minutes\":60,\"discountPaise\":" + discount + "}").ok();
			assertThat((String) preview.at("$.data.current.payModel")).isEqualTo(model);
			long total = paise(preview, "customerTotalPaise");
			long pay = paise(preview, "workerEarningsPaise");
			long tax = paise(preview, "taxPaise");
			long gross = paise(preview, "platformGrossRevenuePaise");
			assertThat(paise(preview, "servicePricePaise")).isEqualTo(amount - discount);
			assertThat(gross).isEqualTo(total - tax - pay);

			String booking = money("/bookings", customer, "{\"kind\":\"INSTANT\",\"serviceTitle\":\"Cleaning\","
					+ "\"minutes\":60,\"preferredExpertId\":\"" + expert.id() + "\""
					+ (coupon == null ? "" : ",\"couponCode\":\"" + coupon + "\"") + "}").ok().at("$.data.id");
			Reply paid = payByWallet(customer, booking).ok();
			assertThat(Math.round(paid.number("$.data.booking.bill.total") * 100)).as("bill for %s", amount)
					.isEqualTo(total);
			Reply offer = get("/experts/me/offers/current", expert).ok();
			post("/experts/me/offers/" + offer.<String>at("$.data.offerId") + "/accept", expert, null).ok();
			complete(customer, expert, booking);

			UUID id = UUID.fromString(booking);
			assertThat(row("select total_paise from bookings where id = ?", id)).isEqualTo(total);
			assertThat(row("select expert_pay_paise from bookings where id = ?", id)).as("pay for %s", amount)
					.isEqualTo(pay);
			assertThat(row("select amount_paise from earning_entries where booking_id = ? and type = 'JOB'", id))
					.isEqualTo(pay);
			assertThat(ledger(id, "CUSTOMER_FUNDS")).isEqualTo(-total);
			assertThat(ledger(id, "WORKER_PAYABLE")).isEqualTo(pay);
			assertThat(ledger(id, "TAX_PAYABLE")).isEqualTo(tax);
			assertThat(ledger(id, "PLATFORM_REVENUE")).isEqualTo(gross);
			Reply money = get("/admin/bookings/" + booking + "/money", admin).ok();
			assertThat(money.number("$.data.revenue.grossPaise")).isEqualTo(gross);
			assertThat(money.number("$.data.revenue.netEstimatePaise"))
					.isEqualTo(paise(preview, "platformNetEstimatePaise"));
		}
	}

	@Test
	void theMoneyBreakdownCountsPaidExtraTimeLikeTheLedger() {
		quietDispatch();
		Login admin = admin();
		Login expert = onlineExpert(admin);
		Login customer = customer();
		topUp(customer, 10_000);
		String booking = instantBooking(customer, expert);
		payByWallet(customer, booking).ok();
		Reply offer = get("/experts/me/offers/current", expert).ok();
		post("/experts/me/offers/" + offer.<String>at("$.data.offerId") + "/accept", expert, null).ok();
		String job = "/experts/me/jobs/" + booking;
		String code = get("/bookings/" + booking, customer).at("$.data.checkInOtp");
		post(job + "/arrive", expert, null).ok();
		upload(job + "/photos/before", expert, PNG).ok();
		post(job + "/start", expert, "{\"code\":\"" + code + "\"}").ok();
		money("/bookings/" + booking + "/extend", customer, "{\"minutes\":15,\"payment\":{\"method\":\"WALLET\"}}").ok();
		put(job + "/tasks", expert, "{\"doneTasks\":[\"mopping\",\"dusting\",\"surfaces\"]}").ok();
		upload(job + "/photos/after", expert, PNG).ok();
		post(job + "/complete", expert, null).ok();

		UUID id = UUID.fromString(booking);
		assertThat(row("select extra_paise from bookings where id = ?", id)).isPositive();
		Reply money = get("/admin/bookings/" + booking + "/money", admin).ok();
		assertThat(money.number("$.data.extraPaise")).isEqualTo(row("select extra_paise from bookings where id = ?", id));
		assertThat(money.number("$.data.revenue.workerPayPaise")).isEqualTo(ledger(id, "WORKER_PAYABLE"));
		assertThat(money.number("$.data.revenue.grossPaise")).isEqualTo(ledger(id, "PLATFORM_REVENUE"));
	}

	private static long paise(Reply preview, String field) {
		return Math.round(preview.number("$.data.current." + field));
	}

	private long row(String sql, Object... args) {
		return jdbc.queryForObject(sql, Long.class, args);
	}

	private long ledger(UUID booking, String account) {
		return row("select coalesce(sum(l.credit_paise - l.debit_paise), 0) from ledger_lines l "
				+ "join ledger_journals j on j.id = l.journal_id where j.booking_id = ? and l.account = ? "
				+ "and j.event_type = 'VISIT'", booking, account);
	}

	private void complete(Login customer, Login expert, String booking) {
		String code = get("/bookings/" + booking, customer).at("$.data.checkInOtp");
		post("/experts/me/jobs/" + booking + "/arrive", expert, null).ok();
		upload("/experts/me/jobs/" + booking + "/photos/before", expert, PNG).ok();
		post("/experts/me/jobs/" + booking + "/start", expert, "{\"code\":\"" + code + "\"}").ok();
		put("/experts/me/jobs/" + booking + "/tasks", expert, "{\"doneTasks\":[\"mopping\",\"dusting\",\"surfaces\"]}")
				.ok();
		upload("/experts/me/jobs/" + booking + "/photos/after", expert, PNG).ok();
		post("/experts/me/jobs/" + booking + "/complete", expert, null).ok();
	}

	// ---------------------------------------------------------------- the state machine

	@Test
	void everyActionOutsideItsStateIsRefusedAndChangesNothing() {
		quietDispatch();
		Login admin = admin();
		Login expert = onlineExpert(admin);
		Login customer = customer();
		topUp(customer, 1000);
		String booking = instantBooking(customer, expert);
		String job = "/experts/me/jobs/" + booking;
		String mine = "/bookings/" + booking;

		Map<String, Supplier<Reply>> actions = new LinkedHashMap<>();
		actions.put("pay", () -> payByWallet(customer, booking));
		actions.put("arrive", () -> post(job + "/arrive", expert, null));
		actions.put("start", () -> post(job + "/start", expert, "{\"code\":\"0000\"}"));
		actions.put("complete", () -> post(job + "/complete", expert, null));
		actions.put("customerNoShow", () -> post(job + "/customer-no-show", expert, null));
		actions.put("rateCustomer", () -> post(job + "/customer-rating", expert, "{\"stars\":4}"));
		actions.put("rate", () -> post(mine + "/rating", customer, "{\"stars\":4,\"extraStar\":false}"));
		actions.put("extend", () -> money(mine + "/extend", customer, "{\"minutes\":15,\"payment\":{\"method\":\"WALLET\"}}"));
		actions.put("tip", () -> money(mine + "/tip", customer, "{\"amount\":20,\"payment\":{\"method\":\"WALLET\"}}"));
		actions.put("workerNoShow", () -> post(mine + "/worker-no-show", customer, "{\"replace\":false}"));
		actions.put("reschedule", () -> post(mine + "/reschedule", customer,
				"{\"startAt\":\"2030-01-01T05:00:00Z\"}"));

		refused(booking, actions, "pay"); // waiting for payment
		payByWallet(customer, booking).ok();
		refused(booking, actions); // confirmed, nobody assigned
		String offer = get("/experts/me/offers/current", expert).at("$.data.offerId");
		jdbc.update("update job_offers set expires_at = now() - interval '1 second' where id = ?", UUID.fromString(offer));
		post("/experts/me/offers/" + offer + "/accept", expert, null).fails(409, "INVALID_STATE");
		post("/admin/bookings/" + booking + "/assign", admin, "{\"expertId\":\"" + expert.id() + "\"}").ok();

		// A busy expert is offered nothing else and cannot be given a second visit.
		Login other = customer();
		topUp(other, 500);
		String second = instantBooking(other, null);
		payByWallet(other, second).ok();
		assertThat(get("/experts/me/offers/current", expert).ok().body()).doesNotContain("offerId");
		post("/admin/bookings/" + second + "/assign", admin, "{\"expertId\":\"" + expert.id() + "\"}")
				.fails(409, "INVALID_STATE");
		assertThatThrownBy(() -> jdbc.update("update bookings set status = 'ASSIGNED', expert_id = ? where id = ?",
				expert.id(), UUID.fromString(second))).hasMessageContaining("duplicate key");

		refused(booking, actions, "arrive"); // assigned
		post(job + "/arrive", expert, null).ok();
		refused(booking, actions, "start"); // arrived: a wrong code and a missing photo are still refused
		String code = get(mine, customer).at("$.data.checkInOtp");
		upload(job + "/photos/before", expert, PNG).ok();
		post(job + "/start", expert, "{\"code\":\"" + code + "\"}").ok();
		refused(booking, actions, "extend", "complete"); // running
		post("/admin/bookings/" + booking + "/cancel", admin, "{\"reason\":\"test\"}").ok();
		refused(booking, actions); // cancelled
		post(mine + "/cancel", customer, null).fails(409, "INVALID_STATE");
		post("/admin/bookings/" + booking + "/cancel", admin, "{\"reason\":\"again\"}").fails(409, "INVALID_STATE");
	}

	/** Each action must fail with a client error; the booking must stay exactly as it was. */
	private void refused(String booking, Map<String, Supplier<Reply>> actions, String... allowed) {
		String before = state(booking);
		actions.forEach((name, action) -> {
			if (!List.of(allowed).contains(name)) {
				Reply r = action.get();
				assertThat(r.status()).as("%s in %s: %s", name, before, r.body()).isBetween(400, 499);
			}
		});
		assertThat(state(booking)).isEqualTo(before);
	}

	private String state(String booking) {
		return jdbc.queryForObject("select concat_ws('|', status, expert_id, total_paise, extra_paise, reschedule_count) "
				+ "from bookings where id = ?", String.class, UUID.fromString(booking));
	}

	@Test
	void repeatingABookingRequestCreatesOneBooking() throws Exception {
		Login customer = customer();
		String body = "{\"kind\":\"INSTANT\",\"serviceTitle\":\"Cleaning\",\"minutes\":60}";
		String once = key();
		var send = (java.util.concurrent.Callable<String>) () -> post("/bookings", customer, body, "Idempotency-Key", once)
				.ok().at("$.data.id");
		assertThat(together(List.of(send, send, send, send)).stream().distinct()).hasSize(1);
		assertThat(row("select count(*) from bookings where customer_id = ?", customer.id())).isEqualTo(1);
		post("/bookings", customer, body).fails(400, "VALIDATION_FAILED");
	}

	// ---------------------------------------------------------------- helpers

	private void apply(String key, String value) {
		if (maker == null) {
			maker = newAdmin();
			checker = newAdmin();
		}
		UUID id = config.draft(maker, key, Target.GLOBAL, value, null, "test");
		config.submit(maker, id);
		config.approve(checker, id, null, true);
	}

	private void set(String key, String value) {
		apply(key, value);
		changed.add(key);
	}

	private UUID newAdmin() {
		return jdbc.queryForObject("insert into users (id, phone_e164, full_name, role) values (gen_random_uuid(), ?, "
				+ "'Config admin', 'ADMIN') returning id", UUID.class, "+91" + randomPhone());
	}
}
