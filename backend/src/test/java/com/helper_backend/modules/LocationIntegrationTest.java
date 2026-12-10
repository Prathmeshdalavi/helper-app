package com.helper_backend.modules;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.helper_backend.IntegrationTestSupport;

import tools.jackson.databind.ObjectMapper;

/**
 * Coverage by circle and by drawn outline. The same assertions run with the application's own geometry
 * and, in the CI job that has the extension, with PostGIS. All zones here are made-up test areas.
 */
class LocationIntegrationTest extends IntegrationTestSupport {

	private static final double KM_PER_DEGREE = 111.195;

	/** An empty part of the map, different in every run. */
	private final double lat = 24 + ThreadLocalRandom.current().nextDouble(3);
	private final double lon = 70 + ThreadLocalRandom.current().nextDouble(10);
	private final List<String> made = new ArrayList<>();

	@AfterEach
	void closeZones() {
		made.forEach(id -> {
			jdbc.update("update service_zones set active = false where id = ?::uuid", id);
			jdbc.update("delete from expert_zones where zone_id = ?::uuid", id);
		});
	}

	private String zone(double latitude, double longitude, double radiusKm) {
		String name = "Geo " + UUID.randomUUID().toString().substring(0, 12);
		put("/admin/zones", admin(), "{\"name\":\"" + name + "\",\"city\":\"Test City\",\"latitude\":" + latitude
				+ ",\"longitude\":" + longitude + ",\"radiusKm\":" + radiusKm + ",\"active\":true}").ok();
		String id = jdbc.queryForObject("select id::text from service_zones where name = ?", String.class, name);
		made.add(id);
		return id;
	}

	/** A square of the given half-width in degrees around a point, as a GeoJSON ring. */
	private static String ring(double latitude, double longitude, double half) {
		String west = number(longitude - half);
		String east = number(longitude + half);
		String south = number(latitude - half);
		String north = number(latitude + half);
		return "[[" + west + "," + south + "],[" + east + "," + south + "],[" + east + "," + north + "],[" + west + ","
				+ north + "],[" + west + "," + south + "]]";
	}

	private static String number(double value) {
		return String.format(Locale.ROOT, "%.6f", value);
	}

	private Reply outline(String zone, String... rings) {
		String geojson = "{\"type\":\"Polygon\",\"coordinates\":[" + String.join(",", rings) + "]}";
		return put("/admin/zones/" + zone + "/boundary", admin(),
				"{\"boundary\":" + new ObjectMapper().writeValueAsString(geojson) + "}");
	}

	private boolean serviceable(Login who, double latitude, double longitude) {
		return get("/zones/check?latitude=" + latitude + "&longitude=" + longitude, who).ok().at("$.data.serviceable");
	}

	private String zoneAt(double latitude, double longitude) {
		Reply found = get("/admin/zones/lookup?latitude=" + latitude + "&longitude=" + longitude, admin()).ok();
		return found.body().contains("\"zone\":{") ? found.at("$.data.zone.id") : null;
	}

	private double north(double km) {
		return lat + km / KM_PER_DEGREE;
	}

	@Test
	void circlesOverlapsAndInactiveZones() {
		Login customer = customer();
		String city = zone(lat, lon, 10);
		String locality = zone(lat, lon, 2);
		assertThat(zoneAt(north(1.9), lon)).isEqualTo(locality); // the smaller of two overlapping zones wins
		assertThat(zoneAt(north(2.1), lon)).isEqualTo(city);
		assertThat(zoneAt(north(9.9), lon)).isEqualTo(city);
		assertThat(zoneAt(north(10.1), lon)).isNull();
		assertThat(serviceable(customer, north(9.9), lon)).isTrue();
		assertThat(serviceable(customer, north(10.1), lon)).isFalse();

		jdbc.update("update service_zones set active = false where id = ?::uuid", locality);
		assertThat(zoneAt(lat, lon)).isEqualTo(city);
	}

	@Test
	void drawnOutlinesWithHolesReplaceTheCircle() {
		String drawn = zone(lat, lon, 1);
		outline(drawn, ring(lat, lon, 0.1), ring(lat, lon, 0.02)).ok();
		assertThat(zoneAt(lat + 0.05, lon)).isEqualTo(drawn); // inside the outline, far outside the 1 km circle
		assertThat(zoneAt(lat, lon)).isNull(); // in the hole
		assertThat(zoneAt(lat + 0.15, lon)).isNull();

		// The outline used when offering work agrees with the one used when booking.
		for (double[] point : new double[][] { { 0.05, 0 }, { 0, 0 }, { 0.15, 0 }, { -0.05, 0.05 }, { 0, -0.101 } }) {
			Boolean offered = jdbc.queryForObject(
					"select zone_outline_covers(boundary_geojson, ?, ?) from service_zones where id = ?::uuid",
					Boolean.class, lat + point[0], lon + point[1], drawn);
			assertThat(offered).isEqualTo(drawn.equals(zoneAt(lat + point[0], lon + point[1])));
		}

		String crossing = "[[" + number(lon) + "," + number(lat) + "],[" + number(lon + 0.1) + "," + number(lat + 0.1)
				+ "],[" + number(lon + 0.1) + "," + number(lat) + "],[" + number(lon) + "," + number(lat + 0.1) + "],["
				+ number(lon) + "," + number(lat) + "]]";
		outline(drawn, crossing).fails(400, "VALIDATION_FAILED");
		outline(drawn, "[[0,0],[1,1],[0,0]]").fails(400, "VALIDATION_FAILED");
		outline(drawn, "[[200,0],[201,0],[201,1],[200,0]]").fails(400, "VALIDATION_FAILED");
		assertThat(jdbc.queryForObject("select boundary_status from service_zones where id = ?::uuid", String.class,
				drawn)).isEqualTo("PROVISIONAL");
	}

	@Test
	void impossibleCoordinatesAreRefusedEverywhere() {
		Login customer = customer();
		Login expert = newExpert();
		zone(lat, lon, 5);
		for (String bad : List.of("latitude=91&longitude=10", "latitude=10&longitude=181", "latitude=NaN&longitude=10",
				"latitude=Infinity&longitude=10", "latitude=abc&longitude=10")) {
			get("/zones/check?" + bad, customer).fails(400, "VALIDATION_FAILED");
			get("/admin/zones/lookup?" + bad, admin()).fails(400, "VALIDATION_FAILED");
		}
		post("/zones/waitlist", customer, "{\"latitude\":91,\"longitude\":10}").fails(400, "VALIDATION_FAILED");
		put("/experts/me/location", expert, "{\"latitude\":12,\"longitude\":999}").fails(400, "VALIDATION_FAILED");
		post("/users/me/addresses", customer, "{\"label\":\"Other\",\"line1\":\"1 Road\",\"line2\":\"Town\","
				+ "\"latitude\":-95,\"longitude\":10}").fails(400, "VALIDATION_FAILED");

		post("/zones/waitlist", customer, "{\"latitude\":10,\"longitude\":10}").ok();
		post("/zones/waitlist", customer, "{\"latitude\":10,\"longitude\":10}").ok();
		assertThat(jdbc.queryForObject("select count(*) from zone_waitlist where user_id = ?", Long.class, customer.id()))
				.isEqualTo(1);
	}

	private Login customerAt(Double latitude, Double longitude) {
		Login c = customer();
		String pin = latitude == null ? "" : ",\"latitude\":" + latitude + ",\"longitude\":" + longitude;
		String address = post("/users/me/addresses", c,
				"{\"label\":\"Other\",\"line1\":\"1 Test Road\",\"line2\":\"Test City\"" + pin + "}").ok().<List<String>>at("$.data[?(@.line1 == '1 Test Road')].id").get(0);
		put("/users/me/addresses/" + address + "/select", c, null).ok();
		topUp(c, 1000);
		return c;
	}

	private boolean isOffered(Login expert, String booking) {
		return get("/experts/me/offers/current", expert).ok().body().contains(booking);
	}

	@Test
	void bookingsFollowTheServiceAreaAndOffersFollowTheExpertsZoneAndDistance() {
		quietDispatch();
		String drawn = zone(lat, lon, 10);
		// Only the northern half of the circle.
		outline(drawn, "[[" + number(lon - 0.05) + "," + number(lat) + "],[" + number(lon + 0.05) + "," + number(lat)
				+ "],[" + number(lon + 0.05) + "," + number(lat + 0.05) + "],[" + number(lon - 0.05) + ","
				+ number(lat + 0.05) + "],[" + number(lon - 0.05) + "," + number(lat) + "]]").ok();
		String wide = zone(lat, lon, 20);

		Login outside = customerAt(north(30), lon);
		money("/bookings", outside, "{\"kind\":\"INSTANT\",\"serviceTitle\":\"Cleaning\",\"minutes\":60}")
				.fails(409, "SLOT_UNAVAILABLE");

		Login expert = onlineExpert(admin());
		put("/admin/experts/" + expert.id() + "/zones", admin(), "{\"zoneIds\":[\"" + drawn + "\"]}").ok();

		// South of the outline: served by the wider zone, but not part of this expert's drawn area.
		Login south = customerAt(north(-1), lon);
		String southern = instantBooking(south, null);
		payByWallet(south, southern).ok();
		assertThat(isOffered(expert, southern)).isFalse();

		Login inside = customerAt(north(1), lon);
		String northern = instantBooking(inside, null);
		payByWallet(inside, northern).ok();
		// A fresh position far beyond the search radius: not offered.
		put("/experts/me/location", expert, "{\"latitude\":" + north(80) + ",\"longitude\":" + lon + "}").ok();
		assertThat(isOffered(expert, northern)).isFalse();
		put("/experts/me/location", expert, "{\"latitude\":" + north(1.5) + ",\"longitude\":" + lon + "}").ok();
		assertThat(isOffered(expert, northern)).isTrue();
		assertThat(wide).isNotNull();

		// An address without a location cannot be checked against the service area, so it is refused.
		money("/bookings", customerAt(null, null), "{\"kind\":\"INSTANT\",\"serviceTitle\":\"Cleaning\",\"minutes\":60}")
				.fails(409, "SLOT_UNAVAILABLE");
	}
}
