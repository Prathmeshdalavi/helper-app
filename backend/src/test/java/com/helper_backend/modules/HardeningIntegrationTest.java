package com.helper_backend.modules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import com.helper_backend.IntegrationTestSupport;
import com.helper_backend.common.provider.Providers;
import com.helper_backend.modules.chat.ChatService;
import com.helper_backend.modules.chat.ChatSocket;
import com.helper_backend.modules.notification.NotificationService;
import com.helper_backend.modules.privacy.EncryptionMaintenance;

/** Access revocation, personal data, export and deletion, outbox, evidence, chat relay and races. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class HardeningIntegrationTest extends IntegrationTestSupport {

	private static final String WALLET = "{\"method\":\"WALLET\"}";
	/** For each push sent: whether a database transaction was open at that moment. */
	private static final ConcurrentLinkedQueue<Boolean> PUSHES_IN_TRANSACTION = new ConcurrentLinkedQueue<>();

	@MockitoBean
	Providers.Push push;

	@LocalServerPort
	int port;
	@Autowired
	EncryptionMaintenance encryption;
	@Autowired
	NotificationService notifications;
	@Autowired
	ChatService chat;
	@Autowired
	ChatSocket socket;

	// ---------------------------------------------------------------- access

	@Test
	void blockingAndSuspensionTakeEffectOnTheNextRequest() {
		Login admin = admin();
		Login customer = customer();
		get("/users/me", customer).ok();
		put("/admin/users/" + customer.id() + "/status", admin, "{\"status\":\"BLOCKED\"}").ok();
		get("/users/me", customer).fails(401, "UNAUTHORIZED");
		get("/catalog/categories", customer).fails(401, "UNAUTHORIZED");
		post("/auth/refresh", null, "{\"refreshToken\":\"" + customer.refresh() + "\"}").fails(401, "UNAUTHORIZED");
		put("/admin/users/" + customer.id() + "/status", admin, "{\"status\":\"ACTIVE\"}").ok();
		get("/users/me", customer).ok();

		Login expert = onlineExpert(admin);
		put("/admin/experts/" + expert.id() + "/status", admin, "{\"status\":\"SUSPENDED\"}").ok();
		get("/experts/me", expert).fails(403, "FORBIDDEN");
		get("/users/me", expert).fails(403, "FORBIDDEN");
		get("/notifications", expert).fails(403, "FORBIDDEN");
		put("/admin/experts/" + expert.id() + "/status", admin, "{\"status\":\"ACTIVE\"}").ok();
		get("/experts/me", expert).ok();
	}

	// ---------------------------------------------------------------- personal data

	@Test
	void personalDetailsAreStoredEncryptedAndOlderRowsAreConverted() {
		Login admin = admin();
		Login expert = onlineExpert(admin);
		String contact = "{\"name\":\"Sunita Pawar\",\"phone\":\"9812345678\",\"relation\":\"Sister\"}";
		post("/safety/contacts", expert, contact).ok();
		post("/safety/contacts", expert, contact).ok();
		Reply contacts = get("/safety/contacts", expert).ok();
		assertThat((Integer) contacts.at("$.data.length()")).isEqualTo(1);
		assertThat(contacts.body()).contains("Sunita Pawar", "9812345678", "Sister");
		post("/experts/me/onboarding/references", expert,
				"{\"name\":\"Ravi Kale\",\"phone\":\"9823456789\",\"relation\":\"Neighbour\"}").ok();
		put("/experts/me/nominee", expert, "{\"name\":\"Kiran Devi\",\"relation\":\"Sibling\"}").ok();
		put("/experts/me/onboarding/date-of-birth", expert, "{\"dateOfBirth\":\"1992-04-17\"}").ok();

		String stored = jdbc.queryForObject("select concat_ws(' ', "
				+ "(select row(c.*)::text from emergency_contacts c where user_id = ?), "
				+ "(select row(r.*)::text from expert_references r where expert_id = ?), "
				+ "(select row(n.*)::text from nominees n where expert_id = ?), "
				+ "(select row(o.*)::text from expert_onboarding o where expert_id = ?))", String.class, expert.id(),
				expert.id(), expert.id(), expert.id());
		assertThat(stored).doesNotContain("Sunita", "9812345678", "Sister", "Ravi", "9823456789", "Neighbour", "Kiran",
				"1992-04-17");
		assertThat(get("/experts/me/onboarding", expert).ok().body()).contains("1992-04-17", "Ravi Kale");

		// A row written before encryption existed.
		jdbc.update("insert into emergency_contacts (user_id, name, phone_e164, relation) values (?, ?, ?, ?)",
				expert.id(), "Old Entry", "+919834567890", "Mother");
		assertThat(get("/safety/contacts", expert).ok().body()).contains("Old Entry");
		assertThat(encryption.encryptPlainValues()).isGreaterThanOrEqualTo(3);
		assertThat(jdbc.queryForObject("select count(*) from emergency_contacts where user_id = ? and "
				+ "(name is not null or phone_e164 is not null or relation is not null)", Integer.class, expert.id()))
				.isZero();
		assertThat(get("/safety/contacts", expert).ok().body()).contains("Old Entry", "9834567890", "Mother");
		assertThat(encryption.encryptPlainValues()).isZero();

		Reply rotation = post("/admin/security/reencrypt", admin, "{}").ok();
		assertThat((String) rotation.at("$.data.keyId")).hasSize(8);
	}

	@Test
	void aPersonCanTakeTheirDataAndDeleteTheAccountOnceNothingIsOwed() {
		Login customer = customer();
		topUp(customer, 100);
		post("/safety/contacts", customer,
				"{\"name\":\"Neha Shah\",\"phone\":\"9845678901\",\"relation\":\"Friend\"}").ok();
		Reply export = get("/users/me/export", customer).ok();
		assertThat(export.body()).contains("Asha Rao", customer.phone(), "12 Lake View", "Neha Shah")
				.doesNotContain("code_hash", "token_hash", "totp");

		assertThat((List<String>) get("/users/me/deletion", customer).ok().at("$.data.blockers"))
				.containsExactly("WALLET_BALANCE");
		String code = requestOtp(customer.phone());
		post("/users/me/deletion", customer, "{\"otp\":\"" + code + "\"}").fails(409, "INVALID_STATE");
		jdbc.update("update wallets set cash_paise = 0, bonus_paise = 0 where user_id = ?", customer.id());
		post("/users/me/deletion", customer, "{\"otp\":\"abcd\"}").fails(400, "OTP_INVALID");
		code = requestOtp(customer.phone());
		post("/users/me/deletion", customer, "{\"otp\":\"" + code + "\"}").ok();

		get("/users/me", customer).fails(401, "UNAUTHORIZED");
		Map<String, Object> row = jdbc.queryForMap("select * from users where id = ?", customer.id());
		assertThat(row).containsEntry("status", "DELETED").containsEntry("full_name", "Deleted user")
				.containsEntry("email", null);
		assertThat((String) row.get("phone_e164")).startsWith("x");
		for (String table : List.of("addresses", "emergency_contacts", "refresh_tokens")) {
			assertThat(jdbc.queryForObject("select count(*) from " + table + " where user_id = ?", Integer.class,
					customer.id())).as(table).isZero();
		}
		// Money records stay.
		assertThat(jdbc.queryForObject("select count(*) from payments where user_id = ?", Integer.class,
				customer.id())).isEqualTo(1);
		put("/admin/users/" + customer.id() + "/status", admin(), "{\"status\":\"ACTIVE\"}").fails(409, "INVALID_STATE");

		// The number is free again and starts a separate account.
		String again = requestOtp(customer.phone());
		Reply fresh = post("/auth/verify-otp", null, "{\"phone\":\"" + customer.phone() + "\",\"otp\":\"" + again
				+ "\",\"name\":\"Asha Rao\"}").ok();
		assertThat((String) fresh.at("$.data.user.id")).isNotEqualTo(customer.id().toString());
	}

	// ---------------------------------------------------------------- outbox

	@Test
	void messagesAreSentOutsideDatabaseTransactionsAndOnlyAfterCommit() {
		Login admin = admin();
		Login expert = onlineExpert(admin);
		String friend = randomPhone();
		post("/experts/me/referrals", expert, "{\"name\":\"Pooja\",\"phone\":\"" + friend + "\"}").ok();
		Map<String, Object> queued = jdbc.queryForMap("select * from sms_outbox where created_by = ?", expert.id());
		assertThat(queued).containsEntry("status", "PENDING");
		assertThat((String) queued.get("phone_enc")).doesNotContain(friend);

		Login customer = customer();
		topUp(customer, 600);
		payByWallet(customer, instantBooking(customer, null)).ok();
		PUSHES_IN_TRANSACTION.clear();
		when(push.send(any(), any(), any())).thenAnswer(call -> {
			PUSHES_IN_TRANSACTION.add(TransactionSynchronizationManager.isActualTransactionActive());
			return new Providers.Delivery(true, true, "SIM");
		});
		drainOutbox();
		assertThat(PUSHES_IN_TRANSACTION).isNotEmpty().containsOnly(false);
		// No SMS provider in tests: the invite waits for a retry instead of being lost.
		Map<String, Object> tried = jdbc.queryForMap("select * from sms_outbox where created_by = ?", expert.id());
		assertThat(tried).containsEntry("status", "PENDING");
		assertThat((Integer) tried.get("attempts")).isEqualTo(1);
		assertThat(tried.get("last_error")).isNotNull();
	}

	private void drainOutbox() {
		for (int i = 0; i < 500 && jdbc.queryForObject("select (select count(*) from notification_outbox "
				+ "where status = 'PENDING' and next_attempt_at <= now()) + (select count(*) from sms_outbox "
				+ "where status = 'PENDING' and next_attempt_at <= now())", Integer.class) > 0; i++) {
			notifications.deliver();
		}
	}

	// ---------------------------------------------------------------- evidence

	@Test
	void aNoShowReportKeepsServerSideEvidenceThatCannotBeEdited() {
		quietDispatch();
		Login admin = admin();
		Login expert = onlineExpert(admin);
		Login customer = customer();
		topUp(customer, 900);
		String id = assigned(admin, expert, customer);
		post("/experts/me/jobs/" + id + "/arrive", expert, null).ok();
		upload("/experts/me/jobs/" + id + "/customer-no-show/photos", expert, PNG).fails(404, "NOT_FOUND");
		jdbc.update("update bookings set arrived_at = now() - interval '16 minutes', "
				+ "start_at = now() - interval '20 minutes' where id = ?::uuid", id);
		post("/experts/me/jobs/" + id + "/customer-no-show", expert, null).ok();
		for (int i = 0; i < 3; i++) {
			upload("/experts/me/jobs/" + id + "/customer-no-show/photos", expert, PNG).ok();
		}
		upload("/experts/me/jobs/" + id + "/customer-no-show/photos", expert, PNG).fails(409, "INVALID_STATE");
		upload("/experts/me/jobs/" + id + "/customer-no-show/photos", onlineExpert(admin), PNG).fails(404, "NOT_FOUND");

		String incident = jdbc.queryForObject("select id::text from booking_incidents where booking_id = ?::uuid",
				String.class, id);
		Reply evidence = get("/admin/incidents/" + incident + "/evidence", admin).ok();
		assertThat((Integer) evidence.at("$.data.length()")).isEqualTo(4);
		assertThat((String) evidence.at("$.data[0].details.bookingStatus")).isEqualTo("ARRIVED");
		assertThat((Boolean) evidence.at("$.data[0].intact")).isTrue();
		assertThat(get("/admin/incidents/" + incident + "/evidence/" + evidence.<String>at("$.data[1].id") + "/photo",
				admin).status()).isEqualTo(200);
		get("/admin/incidents/" + incident + "/evidence", customer).fails(403, "FORBIDDEN");
		assertThatThrownBy(() -> jdbc.update("update incident_evidence set sha256 = 'x' where incident_id = ?::uuid",
				incident)).hasMessageContaining("cannot be changed");
	}

	// ---------------------------------------------------------------- chat across servers

	@Test
	void aMessageStoredByAnotherServerReachesOpenSocketsOnceAndBlockedAccountsAreDisconnected() throws Exception {
		quietDispatch();
		Login admin = admin();
		Login expert = onlineExpert(admin);
		Login customer = customer();
		topUp(customer, 600);
		String id = assigned(admin, expert, customer);

		var received = new LinkedBlockingQueue<String>();
		var closed = new LinkedBlockingQueue<CloseStatus>();
		var headers = new WebSocketHttpHeaders();
		headers.add("Authorization", "Bearer " + expert.access());
		WebSocketSession client = new StandardWebSocketClient().execute(new TextWebSocketHandler() {
			@Override
			protected void handleTextMessage(WebSocketSession session, TextMessage message) {
				received.add(message.getPayload());
			}

			@Override
			public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
				closed.add(status);
			}
		}, headers, URI.create("ws://localhost:" + port + "/ws/chat?bookingId=" + id)).get(5, TimeUnit.SECONDS);
		client.sendMessage(new TextMessage("hello"));
		assertThat(received.poll(5, TimeUnit.SECONDS)).contains("hello");

		// Saved straight to the database, as another server would.
		chat.send(customer.id(), UUID.fromString(id), "from the other server");
		socket.relay();
		socket.relay();
		assertThat(received.poll(5, TimeUnit.SECONDS)).contains("from the other server");
		assertThat(received.poll(500, TimeUnit.MILLISECONDS)).isNull();

		put("/admin/users/" + expert.id() + "/status", admin, "{\"status\":\"BLOCKED\"}").ok();
		client.sendMessage(new TextMessage("still here?"));
		assertThat(closed.poll(5, TimeUnit.SECONDS)).isNotNull();
	}

	// ---------------------------------------------------------------- races

	@Test
	void parallelRequestsCannotSpendOrBookTwice() throws Exception {
		quietDispatch();
		Login admin = admin();
		Login expert = onlineExpert(admin);

		// Money for one visit, two visits paid at the same moment.
		Login customer = customer();
		String first = instantBooking(customer, null);
		String second = instantBooking(customer, null);
		double total = get("/bookings/" + first, customer).ok().number("$.data.bill.total");
		topUp(customer, (int) Math.ceil(total) + 5);
		assertThat(together(List.<Callable<Integer>>of(() -> payByWallet(customer, first).status(),
				() -> payByWallet(customer, second).status()))).containsExactlyInAnyOrder(200, 409);
		assertThat(jdbc.queryForObject("select cash_paise >= 0 and bonus_paise >= 0 from wallets where user_id = ?",
				Boolean.class, customer.id())).isTrue();

		// One expert, two visits assigned at the same moment.
		Login rich = customer();
		topUp(rich, 1500);
		String a = instantBooking(rich, null);
		String b = instantBooking(rich, null);
		payByWallet(rich, a).ok();
		payByWallet(rich, b).ok();
		assertThat(together(List.<Callable<Integer>>of(
				() -> assign(admin, a, expert), () -> assign(admin, b, expert))))
				.containsExactlyInAnyOrder(200, 409);
		assertThat(jdbc.queryForObject("select count(*) from bookings where expert_id = ? and status = 'ASSIGNED'",
				Integer.class, expert.id())).isEqualTo(1);

		// Cancelling while the same visit is reported as a worker no-show: money comes back once.
		String visit = jdbc.queryForObject("select id::text from bookings where expert_id = ? and status = 'ASSIGNED'",
				String.class, expert.id());
		jdbc.update("update bookings set assigned_at = now() - interval '1 hour' where id = ?::uuid", visit);
		together(List.<Callable<Integer>>of(
				() -> money("/bookings/" + visit + "/cancel", rich, "{}").status(),
				() -> post("/bookings/" + visit + "/worker-no-show", rich, "{\"resolution\":\"REFUND\"}").status()));
		assertThat(jdbc.queryForObject("select count(*) from refunds where booking_id = ?::uuid", Integer.class, visit))
				.isLessThanOrEqualTo(1);
		assertThat(jdbc.queryForObject("select coalesce(sum(amount_paise), 0) <= "
				+ "(select total_paise from bookings where id = ?::uuid) from refunds where booking_id = ?::uuid",
				Boolean.class, visit, visit)).isTrue();
		ledgerBalances();
	}

	@Test
	void parallelTipsAndCouponUsesApplyOnce() throws Exception {
		quietDispatch();
		Login admin = admin();
		Login expert = onlineExpert(admin);
		Login customer = customer();
		topUp(customer, 2000);

		String code = "ONCE" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
		put("/admin/coupons", admin, "{\"code\":\"" + code + "\",\"percent\":10,\"minService\":0,"
				+ "\"firstBookingOnly\":false,\"perUserLimit\":1,\"active\":true}").ok();
		Callable<Integer> withCoupon = () -> money("/bookings", customer, "{\"kind\":\"INSTANT\","
				+ "\"serviceTitle\":\"Cleaning\",\"minutes\":60,\"couponCode\":\"" + code + "\"}").status();
		assertThat(together(List.of(withCoupon, withCoupon, withCoupon))).filteredOn(s -> s == 200).hasSize(1);
		assertThat(jdbc.queryForObject("select count(*) from coupon_redemptions where coupon_code = ?", Integer.class,
				code)).isEqualTo(1);

		quietDispatch();
		put("/experts/me/availability", expert, "{\"online\":true}").ok();
		String id = assigned(admin, expert, customer);
		String start = get("/bookings/" + id, customer).at("$.data.checkInOtp");
		post("/experts/me/jobs/" + id + "/arrive", expert, null).ok();
		upload("/experts/me/jobs/" + id + "/photos/before", expert, PNG).ok();
		post("/experts/me/jobs/" + id + "/start", expert, "{\"code\":\"" + start + "\"}").ok();
		put("/experts/me/jobs/" + id + "/tasks", expert, "{\"doneTasks\":[\"mopping\",\"dusting\",\"surfaces\"]}").ok();
		upload("/experts/me/jobs/" + id + "/photos/after", expert, PNG).ok();
		post("/experts/me/jobs/" + id + "/complete", expert, "{}").ok();

		Callable<Integer> tip = () -> money("/bookings/" + id + "/tip", customer,
				"{\"amount\":50,\"payment\":" + WALLET + "}").status();
		assertThat(together(List.of(tip, tip, tip))).containsExactlyInAnyOrder(200, 409, 409);
		assertThat(jdbc.queryForObject("select count(*) from earning_entries where booking_id = ?::uuid "
				+ "and type = 'TIP'", Integer.class, id)).isEqualTo(1);
		ledgerBalances();
	}

	private int assign(Login admin, String booking, Login expert) {
		return call(HttpMethod.POST, "/admin/bookings/" + booking + "/assign", admin,
				"{\"expertId\":\"" + expert.id() + "\"}").status();
	}

	private String assigned(Login admin, Login expert, Login customer) {
		String id = instantBooking(customer, null);
		payByWallet(customer, id).ok();
		assign(admin, id, expert);
		assertThat((String) get("/bookings/" + id, customer).at("$.data.status")).isEqualTo("ASSIGNED");
		return id;
	}

	private void ledgerBalances() {
		assertThat(jdbc.queryForObject("select coalesce(sum(debit_paise) - sum(credit_paise), 0) from ledger_lines",
				Long.class)).isZero();
	}
}
