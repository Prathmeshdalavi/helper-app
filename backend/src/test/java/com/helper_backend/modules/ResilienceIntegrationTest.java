package com.helper_backend.modules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.helper_backend.IntegrationTestSupport;
import com.helper_backend.common.provider.Providers;
import com.helper_backend.modules.notification.NotificationService;
import com.helper_backend.modules.payment.service.PaymentGateway;

/** What happens when many requests arrive at once or a part of a request fails. */
class ResilienceIntegrationTest extends IntegrationTestSupport {

	@MockitoSpyBean
	private PaymentGateway gateway;
	@MockitoBean
	private Providers.Push push;
	@Autowired
	private NotificationService notifications;

	@AfterEach
	void restore() {
		reset(gateway);
	}

	/** More simultaneous bookings than the pool has connections (10) must all get through. */
	@Test
	void aBurstOfBookingsDoesNotStarveTheConnectionPool() throws Exception {
		List<Login> customers = new ArrayList<>();
		for (int i = 0; i < 40; i++) {
			customers.add(customer());
		}
		List<Callable<Integer>> bookings = new ArrayList<>();
		customers.forEach(c -> bookings.add(() -> money("/bookings", c,
				"{\"kind\":\"INSTANT\",\"serviceTitle\":\"Cleaning\",\"minutes\":60}").status()));
		long started = System.nanoTime();
		assertThat(together(bookings)).containsOnly(200);
		assertThat((System.nanoTime() - started) / 1_000_000).isLessThan(5_000); // the pool's wait limit
	}

	@Test
	void aNotificationThatCannotBeSentChangesNothingAndIsTriedAgain() {
		quietDispatch();
		Login customer = customer();
		topUp(customer, 500);
		doThrow(new IllegalStateException("provider down")).when(push).send(any(), any(), any());
		String booking = instantBooking(customer, null);
		payByWallet(customer, booking).ok();
		jdbc.update("update notification_outbox set next_attempt_at = now() where status = 'PENDING'");
		for (int i = 0; i < 50 && waiting(booking, "o.last_error is null") > 0; i++) {
			notifications.deliver();
		}
		assertThat(waiting(booking, "o.status = 'PENDING' and o.last_error = 'IllegalStateException'")).isPositive();
		assertThat(get("/bookings/" + booking, customer).ok().<String>at("$.data.status")).isEqualTo("CONFIRMED");
	}

	private long waiting(String booking, String condition) {
		return jdbc.queryForObject("select count(*) from notification_outbox o join notifications n "
				+ "on n.id = o.notification_id where n.booking_id = ?::uuid and " + condition, Long.class, booking);
	}

	@Test
	void aGatewayThatTimesOutDuringARefundLeavesTheVisitAsItWasAndARetryRefundsOnce() {
		quietDispatch();
		Login customer = customer();
		String booking = instantBooking(customer, null);
		String payment = money("/bookings/" + booking + "/pay", customer, "{\"method\":\"UPI\",\"upiApp\":\"gpay\"}")
				.ok().at("$.data.payment.id");
		post("/payments/" + payment + "/sandbox-complete", customer, "{\"success\":true}").ok();

		doThrow(new IllegalStateException("gateway timeout")).when(gateway).refund(anyString(), anyInt());
		post("/bookings/" + booking + "/cancel", customer, null).fails(500, "INTERNAL_ERROR");
		assertThat(get("/bookings/" + booking, customer).ok().<String>at("$.data.status")).isEqualTo("CONFIRMED");
		assertThat(refunds(booking)).isZero();

		reset(gateway);
		post("/bookings/" + booking + "/cancel", customer, null).ok();
		post("/bookings/" + booking + "/cancel", customer, null);
		assertThat(refunds(booking)).isEqualTo(1);
	}

	private long refunds(String booking) {
		return jdbc.queryForObject("select count(*) from refunds where booking_id = ?::uuid", Long.class, booking);
	}
}
