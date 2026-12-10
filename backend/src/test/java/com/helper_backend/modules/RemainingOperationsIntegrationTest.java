package com.helper_backend.modules;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

import com.helper_backend.IntegrationTestSupport;

/** Operations the journey tests do not pass through. */
class RemainingOperationsIntegrationTest extends IntegrationTestSupport {

	@BeforeEach
	void quiet() {
		quietDispatch();
	}

	@Test
	void editingDecliningFavouritingAndOperations() {
		Login admin = admin();
		Login expert = onlineExpert(admin);
		Login customer = customer();

		String address = get("/users/me/addresses", customer).at("$.data[0].id");
		Reply edited = put("/users/me/addresses/" + address, customer,
				"{\"label\":\"Office\",\"line1\":\"Tower C\",\"line2\":\"HSR Layout, Bengaluru\","
						+ "\"latitude\":19.0330,\"longitude\":73.0297}").ok();
		assertThat((String) edited.at("$.data[0].label")).isEqualTo("Office");

		topUp(customer, 500);
		Reply pending = money("/wallet/topups", customer,
				"{\"amount\":100,\"payment\":{\"method\":\"UPI\",\"upiApp\":\"bhim\"}}").ok();
		get("/payments/" + pending.<String>at("$.data.id"), customer).ok();

		String booking = instantBooking(customer, expert);
		payByWallet(customer, booking).ok();
		String offer = get("/experts/me/offers/current", expert).at("$.data.offerId");
		post("/experts/me/offers/" + offer + "/decline", expert, null).ok();
		// A declined visit is not offered to the same expert again.
		assertThat(get("/experts/me/offers/current", expert).ok().body()).doesNotContain(booking);
		post("/experts/me/offers/" + offer + "/accept", expert, null).fails(409, "INVALID_STATE");

		Login second = onlineExpert(admin);
		jdbc.update("update bookings set preferred_expert_id = ?::uuid where id = ?::uuid", second.id().toString(),
				booking);
		String next = get("/experts/me/offers/current", second).at("$.data.offerId");
		post("/experts/me/offers/" + next + "/accept", second, null).ok();
		get("/experts/me/jobs/" + booking, second).ok();
		put("/bookings/" + booking + "/favourite", customer, "{\"value\":true}").ok();
		Reply experts = put("/customers/me/experts/" + second.id() + "/favourite", customer, "{\"value\":false}").ok();
		assertThat((Boolean) experts.at("$.data[0].favourite")).isFalse();

		post("/experts/me/jobs/" + booking + "/arrive", second, null).ok();
		upload("/experts/me/jobs/" + booking + "/photos/before", second, PNG).ok();
		assertThat(get("/admin/bookings/" + booking + "/photos/before", admin).status()).isEqualTo(200);
		get("/admin/bookings/" + booking + "/photos/after", admin).fails(404, "NOT_FOUND");
		get("/admin/bookings/" + booking, admin).ok();
		get("/admin/kyc?status=verified", admin).ok();

		double before = get("/wallet", customer).number("$.data.balance");
		post("/admin/bookings/" + booking + "/cancel", admin, "{\"reason\":\"Expert could not enter\"}").ok();
		assertThat(get("/wallet", customer).number("$.data.balance")).isEqualTo(before + 168.25);
		post("/admin/bookings/" + booking + "/cancel", admin, "{\"reason\":\"again\"}").fails(409, "INVALID_STATE");

		String day = LocalDate.now().plusDays(5100 + ThreadLocalRandom.current().nextInt(5000)).toString();
		String slot = post("/admin/overtime-slots", admin, "{\"day\":\"" + day
				+ "\",\"startTime\":\"07:00\",\"endTime\":\"10:00\",\"pay\":500,\"capacity\":2}").ok().at("$.data.id");
		put("/experts/me/overtime/" + slot, expert, null).ok();
		call(HttpMethod.DELETE, "/experts/me/overtime/" + slot, expert, null).ok();
		assertThat((List<?>) get("/experts/me/referrals", expert).ok().at("$.data")).isEmpty();
	}
}
