package com.helper_backend.modules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.helper_backend.IntegrationTestSupport;
import com.helper_backend.common.exception.ApiException;
import com.helper_backend.modules.configuration.ConfigContext;
import com.helper_backend.modules.configuration.ConfigurationService;
import com.helper_backend.modules.configuration.ConfigurationService.Target;
import com.helper_backend.modules.configuration.SettingCatalog;
import com.helper_backend.modules.helper.domain.ExpertLevel;
import com.helper_backend.modules.zone.ZoneService;

/**
 * Configuration changes are really committed here, so every test removes what it switched on. History
 * rows stay, as they must.
 */
class ConfigurationIntegrationTest extends IntegrationTestSupport {

	private record Change(String key, Target target) {
	}

	@Autowired
	private ConfigurationService config;
	@Autowired
	private SettingCatalog settings;
	@Autowired
	private ZoneService zones;

	private final List<Change> changed = new ArrayList<>();
	private UUID maker;
	private UUID checker;

	@AfterEach
	void removeOverrides() {
		for (int i = changed.size() - 1; i >= 0; i--) {
			apply(changed.get(i).key(), changed.get(i).target(), null);
		}
		changed.clear();
	}

	@Test
	void theMostSpecificScopeWins() {
		set("pricing.platform-fee-paise", Target.GLOBAL, "2000");
		set("pricing.platform-fee-paise", Target.city("Thane"), "3000");
		set("pricing.platform-fee-paise", Target.category("Cleaning"), "4000");
		var now = config.current();
		var thaneCleaning = new ConfigContext("Thane", null, "Cleaning", "Cleaning", null, null);
		var thaneOther = new ConfigContext("Thane", null, null, "Home help", null, null);
		assertThat(now.get(settings.platformFeePaise, thaneCleaning)).isEqualTo(4000);
		assertThat(now.get(settings.platformFeePaise, thaneOther)).isEqualTo(3000);
		assertThat(now.get(settings.platformFeePaise, ConfigContext.GLOBAL)).isEqualTo(2000);
		set("pricing.platform-fee-paise", Target.service("Cleaning"), "5000");
		assertThat(config.current().get(settings.platformFeePaise, thaneCleaning)).isEqualTo(5000);
	}

	@Test
	void sensitiveChangesNeedASecondPersonAndKeepTheirHistory() {
		admins();
		UUID id = config.draft(maker, "cancellation.complaint-window-hours", Target.GLOBAL, "48", null, "Longer");
		assertThat(config.current().get(settings.complaintWindowHours)).isEqualTo(24);
		config.submit(maker, id);
		assertThatThrownBy(() -> config.approve(maker, id, null, false)).hasMessageContaining("second administrator");
		UUID rival = config.draft(checker, "cancellation.complaint-window-hours", Target.GLOBAL, "72", null, "Other");
		assertThatThrownBy(() -> config.submit(checker, rival)).hasMessageContaining("waiting for approval");
		config.approve(checker, id, "Agreed", false);
		changed.add(new Change("cancellation.complaint-window-hours", Target.GLOBAL));
		assertThat(config.current().get(settings.complaintWindowHours)).isEqualTo(48);

		UUID back = config.rollback(maker, id, "Undo");
		config.submit(maker, back);
		config.approve(checker, back, null, false);
		assertThat(config.current().get(settings.complaintWindowHours)).isEqualTo(24);
		List<Map<String, Object>> history = config.history("cancellation.complaint-window-hours", Target.GLOBAL);
		assertThat(history.get(0)).containsEntry("state", "ACTIVE").containsEntry("oldValue", "48")
				.containsEntry("rollbackOf", id).containsEntry("approvedBy", checker).containsEntry("changedBy", maker);
		assertThat(history).anySatisfy(v -> assertThat(v).containsEntry("id", id).containsEntry("state", "SUPERSEDED")
				.containsEntry("newValue", "48").containsEntry("reason", "Longer"));
		config.reject(checker, submitted("cancellation.complaint-window-hours", Target.GLOBAL, "96"), "No");

		assertThatThrownBy(() -> jdbc.update("update config_versions set value = '1' where id = ?", id))
				.hasMessageContaining("cannot change");
		assertThatThrownBy(() -> jdbc.update("delete from config_versions where id = ?", id))
				.hasMessageContaining("cannot be deleted");
	}

	@Test
	void aFutureChangeWaitsForItsTime() {
		admins();
		UUID id = config.draft(maker, "booking.bookable-days", Target.GLOBAL, "10",
				Instant.now().plus(Duration.ofDays(1)), "Later");
		config.submit(maker, id);
		config.approve(maker, id, null, false); // not sensitive: one person is enough
		changed.add(new Change("booking.bookable-days", Target.GLOBAL));
		assertThat(config.current().get(settings.bookableDays)).isEqualTo(7);
		assertThat(config.at(Instant.now().plus(Duration.ofDays(2))).get(settings.bookableDays)).isEqualTo(10);
		assertThat(config.history("booking.bookable-days", Target.GLOBAL).get(0)).containsEntry("state", "SCHEDULED");
		// A later scheduled removal cancels the plan.
		UUID cancel = config.draft(maker, "booking.bookable-days", Target.GLOBAL, null,
				Instant.now().plus(Duration.ofDays(1)).plusSeconds(60), "Cancel the plan");
		config.submit(maker, cancel);
		config.approve(maker, cancel, null, false);
		assertThat(config.at(Instant.now().plus(Duration.ofDays(2))).get(settings.bookableDays)).isEqualTo(7);
	}

	@Test
	void unsafeOrConflictingValuesAreRefused() {
		admins();
		Login customer = customer();
		assertThatThrownBy(() -> config.draft(customer.id(), "booking.bookable-days", Target.GLOBAL, "9", null, "x"))
				.hasMessageContaining("Administrators only");
		for (String[] bad : new String[][] { { "pricing.service-tax-bp", "-1" }, { "pay.platform-commission-bp", "10001" },
				{ "pricing.platform-fee-paise", "-5" }, { "allocation.weights", "50,25,15,10,10" },
				{ "worker.high-risk-services", "Cleaning" }, { "worker.min-references", "1" },
				{ "cancellation.complaint-window-hours", "1" }, { "app.jwt.secret", "anything" } }) {
			assertThatThrownBy(() -> config.draft(maker, bad[0], Target.GLOBAL, bad[1], null, "x")).as(bad[0])
					.isInstanceOf(ApiException.class);
		}
		assertThatThrownBy(() -> config.draft(maker, "pricing.service-tax-bp", Target.city("Thane"), "500", null, "x"))
				.hasMessageContaining("cannot be set per city");
		UUID tooShort = submitted("booking.max-minutes", Target.GLOBAL, "15");
		assertThatThrownBy(() -> config.approve(checker, tooShort, null, false)).hasMessageContaining("shortest visit");
		UUID noFees = submitted("cancellation.policy", Target.GLOBAL, "APPROVED");
		assertThatThrownBy(() -> config.approve(checker, noFees, null, false)).hasMessageContaining("apps are ready");
		assertThatThrownBy(() -> config.approve(checker, noFees, null, true)).hasMessageContaining("two fees");
		config.withdraw(maker, tooShort);
		config.withdraw(maker, noFees);
	}

	@Test
	void aBookingKeepsItsPricePolicyAndPayWhenSettingsChange() {
		quietDispatch();
		Login admin = admin();
		Login expert = onlineExpert(admin);
		Login customer = customer();
		topUp(customer, 900);
		String id = instantBooking(customer, null);
		payByWallet(customer, id).ok();
		Reply before = get("/bookings/" + id, customer).ok();

		set("pricing.platform-fee-paise", Target.GLOBAL, "5000");
		set("cancellation.arrived-fee-bp", Target.GLOBAL, "2500");
		set("pay.level-weekday-hourly-paise", Target.level(ExpertLevel.SEED), "20000");
		set("pay.level-weekend-hourly-paise", Target.level(ExpertLevel.SEED), "20000");

		Reply after = get("/bookings/" + id, customer).ok();
		assertThat(after.<Object>at("$.data.bill")).isEqualTo(before.at("$.data.bill"));
		post("/admin/bookings/" + id + "/assign", admin, "{\"expertId\":\"" + expert.id() + "\"}").ok();
		assertThat(payOf(id)).isIn(12_000, 14_000);
		post("/experts/me/jobs/" + id + "/arrive", expert, null).ok();
		Reply arrived = get("/bookings/" + id, customer).ok();
		assertThat(arrived.number("$.data.cancellation.fee")).isEqualTo(arrived.number("$.data.bill.total"));
		assertThatThrownBy(() -> jdbc.update("update bookings set terms_snapshot = '{}' where id = ?::uuid", id))
				.hasMessageContaining("cannot change");

		Reply later = money("/bookings", customer(), "{\"kind\":\"INSTANT\",\"serviceTitle\":\"Cleaning\","
				+ "\"minutes\":60}").ok();
		assertThat(later.number("$.data.bill.platformFee")).isEqualTo(50);
	}

	@Test
	void aBookingFromBeforeTheUpgradeKeepsTheShippedPolicy() {
		Login customer = customer();
		String made = instantBooking(customer, null);
		UUID old = UUID.randomUUID();
		// A scheduled, paid visit with no stored terms, as every booking made before this version is.
		jdbc.update("insert into bookings select (jsonb_populate_record(b, jsonb_build_object('id', ?::text, "
				+ "'code', 'OLD' || nextval('booking_code_seq'), 'terms_snapshot', null, 'kind', 'SCHEDULED', "
				+ "'status', 'CONFIRMED', 'paid_with', 'Wallet', 'start_at', now() + interval '1 hour'))).* "
				+ "from bookings b where b.id = ?::uuid", old.toString(), made);
		set("cancellation.fee-paise", Target.GLOBAL, "9900");
		assertThat(get("/bookings/" + old, customer).ok().number("$.data.cancellation.fee")).isEqualTo(49);
		jdbc.update("update bookings set status = 'CANCELLED' where id = ?", old);
	}

	@Test
	void aDrawnZoneDecidesCoverageAndLocalPrice() {
		String expected = System.getenv("TEST_EXPECT_POSTGIS");
		if (expected != null) {
			assertThat(zones.usesPostgis()).isEqualTo(Boolean.parseBoolean(expected));
		}
		Login admin = admin();
		String name = "T-" + UUID.randomUUID().toString().substring(0, 8);
		// Far out at sea, so no other test or seeded zone overlaps it.
		zones.save(admin.id(), name, "Thane", 10.0, 66.0, 5, true);
		UUID zone = jdbc.queryForObject("select id from service_zones where name = ?", UUID.class, name);
		try {
			assertThat(zones.zoneAt(10.02, 66.0)).map(ZoneService.Zone::id).contains(zone);
			assertThat(zones.zoneAt(10.2, 66.0)).isEmpty();
			zones.boundary(admin.id(), zone, "{\"type\":\"Polygon\",\"coordinates\":"
					+ "[[[66.1,10.1],[66.2,10.1],[66.2,10.2],[66.1,10.2],[66.1,10.1]]]}", false);
			assertThat(zones.zoneAt(10.15, 66.15)).map(ZoneService.Zone::id).contains(zone);
			assertThat(zones.zoneAt(10.02, 66.0)).isEmpty();
			assertThatThrownBy(() -> zones.boundary(admin.id(), zone, "{\"type\":\"Point\"}", false))
					.isInstanceOf(ApiException.class);

			set("pricing.platform-fee-paise", Target.zone(zone), "7000");
			Login customer = customer();
			List<String> address = post("/users/me/addresses", customer, "{\"label\":\"Sea\",\"line1\":\"Test house\","
					+ "\"line2\":\"Test area\",\"latitude\":10.15,\"longitude\":66.15}").ok()
					.at("$.data[?(@.label == 'Sea')].id");
			Reply booked = money("/bookings", customer, "{\"kind\":\"INSTANT\",\"serviceTitle\":\"Cleaning\","
					+ "\"minutes\":60,\"addressId\":\"" + address.get(0) + "\"}").ok();
			assertThat(booked.number("$.data.bill.platformFee")).isEqualTo(70);
		} finally {
			jdbc.update("update service_zones set active = false where id = ?", zone);
		}
	}

	private int payOf(String booking) {
		return jdbc.queryForObject("select expert_pay_paise from bookings where id = ?::uuid", Integer.class, booking);
	}

	private void admins() {
		if (maker == null) {
			maker = newAdmin();
			checker = newAdmin();
		}
	}

	private UUID newAdmin() {
		UUID id = customer().id();
		jdbc.update("update users set role = 'ADMIN' where id = ?", id);
		return id;
	}

	private UUID submitted(String key, Target target, String value) {
		UUID id = config.draft(maker, key, target, value, null, "test");
		config.submit(maker, id);
		return id;
	}

	private void apply(String key, Target target, String value) {
		admins();
		config.approve(checker, submitted(key, target, value), null, true);
	}

	private void set(String key, Target target, String value) {
		apply(key, target, value);
		changed.add(new Change(key, target));
	}
}
