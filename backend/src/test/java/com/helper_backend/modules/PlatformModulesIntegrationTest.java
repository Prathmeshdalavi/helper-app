package com.helper_backend.modules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import com.helper_backend.IntegrationTestSupport;
import com.helper_backend.modules.notification.NotificationService;

/** Notifications, ledger, chat (REST and WebSocket), safety, zones, assignment and OTP lockout. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PlatformModulesIntegrationTest extends IntegrationTestSupport {

	@LocalServerPort
	int port;

	@Autowired
	NotificationService notifications;

	@Test
	void aVisitFeedsTheLedgerNotificationsChatAndComplaints() throws Exception {
		quietDispatch();
		Login admin = admin();
		Login expert = onlineExpert(admin);
		Login customer = customer();
		Login stranger = customer();
		topUp(customer, 600);
		String booking = instantBooking(customer, null);
		payByWallet(customer, booking).ok();

		Reply candidates = get("/admin/bookings/" + booking + "/candidates", admin).ok();
		assertThat(candidates.body()).contains(expert.id().toString());
		post("/admin/bookings/" + booking + "/assign", admin, "{\"expertId\":\"" + expert.id() + "\"}").ok();

		// Live chat: only the two people on the booking.
		var received = new LinkedBlockingQueue<String>();
		var headers = new WebSocketHttpHeaders();
		headers.add("Authorization", "Bearer " + expert.access());
		WebSocketSession socket = new StandardWebSocketClient().execute(new TextWebSocketHandler() {
			@Override
			protected void handleTextMessage(WebSocketSession session, TextMessage message) {
				received.add(message.getPayload());
			}
		}, headers, URI.create("ws://localhost:" + port + "/ws/chat?bookingId=" + booking)).get(5, TimeUnit.SECONDS);
		socket.sendMessage(new TextMessage("On my way"));
		assertThat(received.poll(5, TimeUnit.SECONDS)).contains("On my way");
		post("/chat/" + booking + "/messages", customer, "{\"body\":\"Ring the bell\"}").ok();
		assertThat(received.poll(5, TimeUnit.SECONDS)).contains("Ring the bell");
		socket.close();
		assertThat((Integer) get("/chat/" + booking + "/messages", customer).at("$.data.length()")).isEqualTo(2);
		get("/chat/" + booking + "/messages", stranger).fails(404, "NOT_FOUND");
		assertThat((Boolean) post("/safety/bookings/" + booking + "/call", customer, null).ok()
				.at("$.data.simulated")).isTrue();

		// Finish the visit.
		String code = get("/bookings/" + booking, customer).at("$.data.checkInOtp");
		String out = get("/bookings/" + booking, customer).at("$.data.checkOutOtp");
		post("/experts/me/jobs/" + booking + "/arrive", expert, null).ok();
		upload("/experts/me/jobs/" + booking + "/photos/before", expert, PNG).ok();
		post("/experts/me/jobs/" + booking + "/start", expert, "{\"code\":\"" + code + "\"}").ok();
		put("/experts/me/jobs/" + booking + "/tasks", expert,
				"{\"doneTasks\":[\"mopping\",\"dusting\",\"surfaces\"]}").ok();
		upload("/experts/me/jobs/" + booking + "/photos/after", expert, PNG).ok();
		post("/experts/me/jobs/" + booking + "/complete", expert, "{\"checkOutCode\":\"" + out + "\"}").ok();

		// Ledger: balanced, one journal per event, and it cannot be rewritten.
		assertThat(jdbc.queryForObject("select sum(debit_paise) - sum(credit_paise) from ledger_lines", Long.class))
				.isZero();
		assertThat(jdbc.queryForObject("select count(*) from ledger_journals where booking_id = ?::uuid "
				+ "and event_type = 'VISIT'", Integer.class, booking)).isEqualTo(1);
		assertThatThrownBy(() -> jdbc.update("update ledger_lines set debit_paise = debit_paise"))
				.hasMessageContaining("append-only");

		// Notifications: stored once each, then delivered by the outbox.
		// Delivery goes in batches of 100, and the shared test database may hold a backlog.
		for (int i = 0; i < 100 && jdbc.queryForObject("select count(*) from notification_outbox "
				+ "where status = 'PENDING' and next_attempt_at <= now()", Integer.class) > 0; i++) {
			notifications.deliver();
		}
		Reply inbox = get("/notifications", customer).ok();
		assertThat(inbox.body()).contains("BOOKING_ASSIGNED", "BOOKING_COMPLETED");
		assertThat(jdbc.queryForObject("select count(*) from notification_outbox o join notifications n "
				+ "on n.id = o.notification_id where n.booking_id = ?::uuid and o.status <> 'SENT'", Integer.class,
				booking)).isZero();

		// Complaint with a refund, exactly once.
		String complaint = post("/safety/bookings/" + booking + "/complaints", customer,
				"{\"category\":\"SERVICE\",\"description\":\"The floor was missed\"}").ok().at("$.data.id");
		post("/safety/bookings/" + booking + "/complaints", stranger,
				"{\"category\":\"SERVICE\",\"description\":\"Not mine\"}").fails(404, "NOT_FOUND");
		put("/admin/complaints/" + complaint, admin,
				"{\"upheld\":true,\"resolution\":\"Part refund\",\"refund\":50}").ok();
		put("/admin/complaints/" + complaint, admin,
				"{\"upheld\":true,\"resolution\":\"Again\",\"refund\":50}").fails(409, "INVALID_STATE");

		// After blocking, this expert is no longer offered the customer's visits.
		post("/safety/bookings/" + booking + "/block", customer, "{\"reason\":\"test\"}").ok();
		String next = instantBooking(customer, null);
		payByWallet(customer, next).ok();
		assertThat(get("/experts/me/offers/current", expert).ok().body()).doesNotContain("offerId");
	}

	@Test
	void contactsZonesAndOtpLockout() {
		Login admin = admin();
		Login customer = customer();
		for (String phone : new String[] { "9811111111", "9822222222" }) {
			post("/safety/contacts", customer,
					"{\"name\":\"Ravi\",\"phone\":\"" + phone + "\",\"relation\":\"Brother\"}").ok();
		}
		post("/safety/contacts", customer, "{\"name\":\"Uma\",\"phone\":\"9833333333\",\"relation\":\"Sister\"}")
				.fails(409, "INVALID_STATE");

		String zone = "Test zone " + key().substring(0, 8);
		String body = "{\"name\":\"" + zone + "\",\"city\":\"Thane\",\"latitude\":19.2,\"longitude\":72.97,"
				+ "\"radiusKm\":3,\"active\":";
		put("/admin/zones", admin, body + "true}").ok();
		assertThat((Boolean) get("/zones/check?latitude=19.201&longitude=72.971", customer).ok()
				.at("$.data.serviceable")).isTrue();
		assertThat((Boolean) get("/zones/check?latitude=12.9&longitude=77.6", customer).ok()
				.at("$.data.serviceable")).isFalse();
		post("/zones/waitlist", customer, "{\"latitude\":12.9,\"longitude\":77.6}").ok();
		put("/admin/zones", admin, body + "false}").ok();

		String phone = randomPhone();
		String right = requestOtp(phone);
		String wrong = right.equals("0000") ? "1111" : "0000";
		String guess = "{\"phone\":\"" + phone + "\",\"otp\":\"" + wrong + "\"}";
		for (int i = 0; i < 4; i++) {
			post("/auth/verify-otp", null, guess).fails(400, "OTP_INVALID");
		}
		post("/auth/verify-otp", null, guess).fails(429, "OTP_LOCKED");
		post("/auth/send-otp", null, "{\"phone\":\"" + phone + "\"}").fails(429, "RATE_LIMITED");
	}
}
