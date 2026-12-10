package com.helper_backend.modules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.helper_backend.IntegrationTestSupport;
import com.helper_backend.common.security.Crypto;
import com.helper_backend.modules.payment.service.PaymentGateway;

/**
 * After every money flow the ledger must still agree with the wallets, the open bookings and the
 * experts' earnings. The gateway is the sandbox: no real money moves.
 */
class FinancialIntegrityIntegrationTest extends IntegrationTestSupport {

	private static final String SECRET = "test-only-webhook-secret-0123456789-abc";
	private static final String UPI = "{\"method\":\"UPI\",\"upiApp\":\"gpay\"}";

	@MockitoSpyBean
	private PaymentGateway gateway;

	@AfterEach
	void restoreGateway() {
		reset(gateway);
	}

	// ---------------------------------------------------------------- the invariants

	/** Held for a customer: her wallet, open visits, and kept fees whose beneficiary is not yet decided. */
	private void assertCustomerFunds(Login customer) {
		long ledger = sum("select coalesce(sum(credit_paise - debit_paise), 0) from ledger_lines "
				+ "where account = 'CUSTOMER_FUNDS' and party_id = ?", customer.id());
		long wallet = sum("select coalesce(sum(cash_paise + bonus_paise), 0) from wallets where user_id = ?",
				customer.id());
		long open = sum("select coalesce(sum(p.amount_paise), 0) from payments p join bookings b on b.id = p.booking_id "
				+ "where p.user_id = ? and p.status = 'SUCCEEDED' and p.purpose in ('BOOKING', 'EXTENSION') "
				+ "and b.status not in ('COMPLETED', 'CANCELLED') "
				+ "and not exists (select 1 from refunds r where r.payment_id = p.id)", customer.id());
		long kept = sum("select coalesce(sum(cancel_fee_paise), 0) from bookings where customer_id = ? "
				+ "and status = 'CANCELLED'", customer.id())
				- sum("select coalesce(sum(e.amount_paise), 0) from earning_entries e join bookings b "
						+ "on b.id = e.booking_id where b.customer_id = ? and b.status = 'CANCELLED'", customer.id());
		assertThat(ledger).as("ledger = wallet %s + open visits %s + kept fees %s", wallet, open, kept)
				.isEqualTo(wallet + open + kept);
		assertThat(sum("select coalesce(sum(amount_paise), 0) from wallet_entries where user_id = ?", customer.id()))
				.as("wallet history adds up to the balance").isEqualTo(wallet);
	}

	/** What is owed to an expert is what she earned, less what she was already paid or holds. */
	private void assertWorkerPayable(Login expert) {
		long ledger = sum("select coalesce(sum(credit_paise - debit_paise), 0) from ledger_lines "
				+ "where account = 'WORKER_PAYABLE' and party_id = ?", expert.id());
		long earned = sum("select coalesce(sum(case when type in ('PRODUCT_COST', 'CASH_COLLECTED') then -amount_paise "
				+ "when type = 'EARLY_PAYOUT' then 0 else amount_paise end), 0) from earning_entries where expert_id = ?",
				expert.id());
		long paid = sum("select coalesce(sum(amount_paise), 0) from payouts where expert_id = ? and status = 'paid'",
				expert.id());
		assertThat(ledger).as("payable = earned %s - paid %s", earned, paid).isEqualTo(earned - paid);
	}

	private long sum(String sql, Object... args) {
		return jdbc.queryForObject(sql, Long.class, args);
	}

	private long revenueOf(String booking) {
		return sum("select coalesce(sum(l.credit_paise - l.debit_paise), 0) from ledger_lines l "
				+ "join ledger_journals j on j.id = l.journal_id where l.account = 'PLATFORM_REVENUE' "
				+ "and j.booking_id = ?", UUID.fromString(booking));
	}

	private long refunds(String booking) {
		return sum("select coalesce(sum(amount_paise), 0) from refunds where booking_id = ?", UUID.fromString(booking));
	}

	// ---------------------------------------------------------------- helpers

	private Reply payByUpi(Login customer, String booking) {
		Reply p = money("/bookings/" + booking + "/pay", customer, UPI).ok();
		post("/payments/" + p.<String>at("$.data.payment.id") + "/sandbox-complete", customer, "{\"success\":true}").ok();
		return p;
	}

	private void accept(Login expert, String booking) {
		Reply offer = get("/experts/me/offers/current", expert).ok();
		assertThat((String) offer.at("$.data.job.id")).isEqualTo(booking);
		post("/experts/me/offers/" + offer.<String>at("$.data.offerId") + "/accept", expert, null).ok();
	}

	private void start(Login customer, Login expert, String booking) {
		String code = get("/bookings/" + booking, customer).at("$.data.checkInOtp");
		post("/experts/me/jobs/" + booking + "/arrive", expert, null).ok();
		upload("/experts/me/jobs/" + booking + "/photos/before", expert, PNG).ok();
		post("/experts/me/jobs/" + booking + "/start", expert, "{\"code\":\"" + code + "\"}").ok();
	}

	private Reply finish(Login expert, String booking) {
		put("/experts/me/jobs/" + booking + "/tasks", expert, "{\"doneTasks\":[\"mopping\",\"dusting\",\"surfaces\"]}")
				.ok();
		upload("/experts/me/jobs/" + booking + "/photos/after", expert, PNG).ok();
		return post("/experts/me/jobs/" + booking + "/complete", expert, null);
	}

	private Reply webhook(String providerRef, int paise, String status) {
		String body = "{\"eventId\":\"" + key() + "\",\"providerRef\":\"" + providerRef + "\",\"status\":\"" + status
				+ "\",\"amountPaise\":" + paise + "}";
		String ts = String.valueOf(System.currentTimeMillis() / 1000);
		return post("/payments/webhook", null, body, "X-Timestamp", ts, "X-Signature",
				Crypto.hmacHex(SECRET, ts + "." + body));
	}

	private String complain(Login customer, String booking) {
		return post("/safety/bookings/" + booking + "/complaints", customer,
				"{\"category\":\"SERVICE\",\"description\":\"The floor was not mopped\"}").ok().at("$.data.id");
	}

	// ---------------------------------------------------------------- flows

	@Test
	void walletVisitWithBonusExtensionAndTipKeepsTheLedgerWhole() {
		quietDispatch();
		Login admin = admin();
		Login expert = onlineExpert(admin);
		Login customer = customer();
		topUp(customer, 600);
		assertCustomerFunds(customer); // includes the 30 rupee bonus

		String booking = instantBooking(customer, expert);
		payByWallet(customer, booking).ok();
		assertCustomerFunds(customer);
		accept(expert, booking);
		start(customer, expert, booking);
		money("/bookings/" + booking + "/extend", customer, "{\"minutes\":15,\"payment\":{\"method\":\"WALLET\"}}").ok();
		assertCustomerFunds(customer);
		finish(expert, booking).ok();
		money("/bookings/" + booking + "/tip", customer, "{\"amount\":50,\"payment\":{\"method\":\"WALLET\"}}").ok();

		assertCustomerFunds(customer);
		assertWorkerPayable(expert);
		long total = sum("select total_paise + extra_paise from bookings where id = ?", UUID.fromString(booking));
		long tax = sum("select tax_paise from bookings where id = ?", UUID.fromString(booking));
		long pay = sum("select expert_pay_paise from bookings where id = ?", UUID.fromString(booking));
		assertThat(revenueOf(booking)).isEqualTo(total - tax - pay);
		// A second completion changes nothing.
		post("/experts/me/jobs/" + booking + "/complete", expert, null).fails(409, "INVALID_STATE");
		assertWorkerPayable(expert);
	}

	@Test
	void aKeptCancellationFeeIsNotBookedAsRevenueAndTheRestGoesBackToTheSource() {
		quietDispatch();
		Login expert = onlineExpert(admin());
		Login customer = customer();
		String booking = instantBooking(customer, expert);
		payByUpi(customer, booking);
		accept(expert, booking);
		assertCustomerFunds(customer);

		post("/bookings/" + booking + "/cancel", customer, null).ok();
		long total = sum("select total_paise from bookings where id = ?", UUID.fromString(booking));
		long fee = sum("select cancel_fee_paise from bookings where id = ?", UUID.fromString(booking));
		assertThat(fee).isPositive();
		assertThat(refunds(booking)).isEqualTo(total - fee);
		assertThat(revenueOf(booking)).as("nobody has decided who receives the fee").isZero();
		assertCustomerFunds(customer);
		post("/bookings/" + booking + "/cancel", customer, null).fails(409, "INVALID_STATE");
		assertThat(refunds(booking)).isEqualTo(total - fee);
	}

	@Test
	void operationsCancellingARunningVisitAlsoReturnsPaidExtraTime() {
		quietDispatch();
		Login admin = admin();
		Login expert = onlineExpert(admin);
		Login customer = customer();
		topUp(customer, 600);
		String booking = instantBooking(customer, expert);
		payByWallet(customer, booking).ok();
		accept(expert, booking);
		start(customer, expert, booking);
		money("/bookings/" + booking + "/extend", customer, "{\"minutes\":15,\"payment\":{\"method\":\"WALLET\"}}").ok();

		post("/admin/bookings/" + booking + "/cancel", admin, "{\"reason\":\"The expert fell ill\"}").ok();
		assertThat(get("/wallet", customer).number("$.data.balance")).isEqualTo(630);
		assertCustomerFunds(customer);
	}

	@Test
	void aComplaintRefundWaitsForTheVisitToEndAndIsPaidByThePlatformOnce() {
		quietDispatch();
		Login admin = admin();
		Login expert = onlineExpert(admin);
		Login customer = customer();
		topUp(customer, 600);
		String booking = instantBooking(customer, expert);
		payByWallet(customer, booking).ok();
		accept(expert, booking);
		String complaint = complain(customer, booking);
		String refund = "{\"upheld\":true,\"resolution\":\"Sorry\",\"refund\":50}";
		put("/admin/complaints/" + complaint, admin, refund).fails(409, "INVALID_STATE");

		start(customer, expert, booking);
		finish(expert, booking).ok();
		long earned = revenueOf(booking);
		double before = get("/wallet", customer).number("$.data.balance");
		put("/admin/complaints/" + complaint, admin, refund).ok();
		put("/admin/complaints/" + complaint, admin, refund).fails(409, "INVALID_STATE");

		assertThat(get("/wallet", customer).number("$.data.balance")).isEqualTo(before + 50);
		assertThat(revenueOf(booking)).isEqualTo(earned - 5000);
		assertCustomerFunds(customer);
		assertWorkerPayable(expert);
	}

	@Test
	void aProviderRepeatingItselfNeverRefundsTwice() throws Exception {
		Login customer = customer();
		String booking = instantBooking(customer, null);
		Reply first = money("/bookings/" + booking + "/pay", customer, UPI).ok();
		Reply second = money("/bookings/" + booking + "/pay", customer, UPI).ok(); // replaces the first attempt
		int paise = (int) sum("select total_paise from bookings where id = ?", UUID.fromString(booking));
		webhook(second.at("$.data.payment.providerRef"), paise, "SUCCEEDED").ok();
		clearInvocations(gateway);

		String stale = first.at("$.data.payment.providerRef");
		Callable<Integer> late = () -> webhook(stale, paise, "SUCCEEDED").status();
		assertThat(together(List.of(late, late, late))).containsOnly(200);
		webhook(stale, paise, "SUCCEEDED").ok();

		verify(gateway, times(1)).refund(anyString(), anyInt());
		assertThat(refunds(booking)).isEqualTo(paise);
		assertCustomerFunds(customer);
	}

	@Test
	void aRefundTheGatewayCannotFinishStaysPendingAndOutOfTheLedger() {
		quietDispatch();
		Login customer = customer();
		String booking = instantBooking(customer, null);
		payByUpi(customer, booking);
		doReturn(false).when(gateway).refund(anyString(), anyInt());
		post("/bookings/" + booking + "/cancel", customer, null).ok();

		assertThat(jdbc.queryForObject("select status from refunds where booking_id = ?", String.class,
				UUID.fromString(booking))).isEqualTo("PENDING");
		assertThat(sum("select count(*) from ledger_journals where booking_id = ? and event_type = 'REFUND'",
				UUID.fromString(booking))).isZero();
	}

	@Test
	void aFailedPaymentLeavesNoMoneyAndNoConfirmedVisit() {
		Login customer = customer();
		String booking = instantBooking(customer, null);
		Reply p = money("/bookings/" + booking + "/pay", customer, UPI).ok();
		post("/payments/" + p.<String>at("$.data.payment.id") + "/sandbox-complete", customer, "{\"success\":false}").ok();
		assertThat((String) get("/bookings/" + booking, customer).at("$.data.status")).isEqualTo("PENDING_PAYMENT");

		// A wallet payment that cannot be covered rolls back completely.
		payByWallet(customer, booking).fails(409, "INSUFFICIENT_BALANCE");
		assertThat(sum("select count(*) from payments where booking_id = ? and method = 'WALLET'",
				UUID.fromString(booking))).isZero();
		assertCustomerFunds(customer);
	}

	@Test
	void adjustmentsAndPayoutsAreJournalledAndNeedARetryKey() throws Exception {
		Login admin = admin();
		Login expert = onlineExpert(admin);
		String path = "/admin/experts/" + expert.id();
		String incentive = "{\"type\":\"INCENTIVE\",\"amount\":2000}";
		post(path + "/earnings", admin, incentive).fails(400, "VALIDATION_FAILED");
		post(path + "/payouts", admin, "{\"amount\":100}").fails(400, "VALIDATION_FAILED");

		String once = key();
		Callable<Integer> add = () -> post(path + "/earnings", admin, incentive, "Idempotency-Key", once).status();
		assertThat(together(List.of(add, add, add))).containsOnly(200);
		assertThat(sum("select count(*) from earning_entries where expert_id = ?", expert.id())).isEqualTo(1);
		money(path + "/earnings", admin, "{\"type\":\"CASH_COLLECTED\",\"amount\":300}").ok();
		assertWorkerPayable(expert);

		post("/experts/me/shop/orders", expert, "{\"itemId\":\"" + jdbc.queryForObject(
				"select id from shop_items where not sold_out order by price_paise limit 1", Object.class) + "\"}").ok();
		assertWorkerPayable(expert);

		put("/experts/me/payout-account", expert, "{\"kind\":\"UPI\",\"upiId\":\"meena@okbank\"}").ok();
		String payout = money(path + "/payouts", admin, "{\"amount\":200}").ok().at("$.data.id");
		put("/admin/payouts/" + payout, admin, "{\"status\":\"paid\"}").ok();
		put("/admin/payouts/" + payout, admin, "{\"status\":\"paid\"}").fails(409, "INVALID_STATE");
		put("/admin/payouts/" + payout, admin, "{\"status\":\"failed\"}").fails(409, "INVALID_STATE");
		assertWorkerPayable(expert);
		assertThat(sum("select coalesce(sum(debit_paise - credit_paise), 0) from ledger_lines")).isZero();
	}

	@Test
	void theDatabaseKeepsMoneyHistory() {
		Login customer = customer();
		topUp(customer, 100);
		for (String sql : List.of("update wallet_entries set amount_paise = 1 where user_id = ?",
				"delete from wallet_entries where user_id = ?", "delete from payments where user_id = ?",
				"update wallets set cash_paise = -1 where user_id = ?")) {
			assertThatThrownBy(() -> jdbc.update(sql, customer.id())).as(sql).isInstanceOf(RuntimeException.class);
		}
		Login expert = onlineExpert(admin());
		money("/admin/experts/" + expert.id() + "/earnings", admin(), "{\"type\":\"INCENTIVE\",\"amount\":10}").ok();
		for (String sql : List.of("update earning_entries set amount_paise = 1 where expert_id = ?",
				"delete from earning_entries where expert_id = ?")) {
			assertThatThrownBy(() -> jdbc.update(sql, expert.id())).as(sql).isInstanceOf(RuntimeException.class);
		}
		assertThatThrownBy(() -> jdbc.update("insert into earning_entries (expert_id, type, amount_paise, occurred_on, "
				+ "payout_id) values (?, 'EARLY_PAYOUT', 100, current_date, gen_random_uuid())", expert.id()))
				.as("an entry cannot point at a payout that does not exist").isInstanceOf(RuntimeException.class);
	}

	@Test
	void twoExpertsRacingForOneVisitGetOneAssignment() throws Exception {
		quietDispatch();
		Login admin = admin();
		Login first = onlineExpert(admin);
		Login second = onlineExpert(admin);
		Login customer = customer();
		topUp(customer, 600);
		String booking = instantBooking(customer, null);
		payByWallet(customer, booking).ok();
		String one = get("/experts/me/offers/current", first).at("$.data.offerId");
		String two = get("/experts/me/offers/current", second).at("$.data.offerId");

		assertThat(together(List.<Callable<Integer>>of(
				() -> post("/experts/me/offers/" + one + "/accept", first, null).status(),
				() -> post("/experts/me/offers/" + two + "/accept", second, null).status())))
				.containsExactlyInAnyOrder(200, 409);
		assertCustomerFunds(customer);
	}
}
