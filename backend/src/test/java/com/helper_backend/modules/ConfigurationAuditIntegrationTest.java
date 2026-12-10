package com.helper_backend.modules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.helper_backend.IntegrationTestSupport;
import com.helper_backend.common.exception.ApiException;
import com.helper_backend.modules.booking.service.BookingMaintenanceJob;
import com.helper_backend.modules.booking.service.ScheduleRules;
import com.helper_backend.modules.configuration.ConfigContext;
import com.helper_backend.modules.configuration.ConfigSnapshot;
import com.helper_backend.modules.configuration.ConfigurationService;
import com.helper_backend.modules.configuration.ConfigurationService.Target;
import com.helper_backend.modules.configuration.Setting;
import com.helper_backend.modules.configuration.SettingCatalog;
import com.helper_backend.modules.helper.domain.ExpertLevel;
import com.helper_backend.modules.pricing.PricingService;

/**
 * Every setting in the catalogue: its shipped value, what it refuses, where it may be set, and the whole
 * approval cycle. Whole-catalogue changes are scheduled far in the future, so they never affect other tests.
 */
class ConfigurationAuditIntegrationTest extends IntegrationTestSupport {

	private static final Pattern RANGE = Pattern.compile("from (-?\\d+) to (\\d+)");

	@Autowired
	private ConfigurationService config;
	@Autowired
	private SettingCatalog settings;
	@Autowired
	private PricingService pricing;
	@Autowired
	private ScheduleRules schedule;
	@Autowired
	private BookingMaintenanceJob maintenance;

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

	// ---------------------------------------------------------------- the catalogue

	@Test
	void everySettingAcceptsItsShippedValueAndRefusesBadOnes() {
		for (Setting<?> s : settings.all()) {
			String shipped = SettingCatalog.asText(s.fallback(ConfigContext.GLOBAL));
			if (!shipped.isEmpty()) {
				assertThat((Object) s.parse(shipped)).as(s.key()).isEqualTo(s.fallback(ConfigContext.GLOBAL));
			}
			for (String bad : badValues(s)) {
				assertThatThrownBy(() -> s.parse(bad)).as("%s must refuse '%s'", s.key(), bad)
						.isInstanceOf(RuntimeException.class);
			}
			Matcher range = RANGE.matcher(String.valueOf(s.rule()));
			if (range.find()) {
				s.parse(range.group(1));
				s.parse(range.group(2));
			}
		}
	}

	@Test
	void everySettingFollowsTheWholeApprovalCycle() {
		admins();
		Instant later = Instant.now().plus(Duration.ofDays(400));
		Set<String> conflicting = new TreeSet<>();
		for (Setting<?> s : settings.all()) {
			Target target = s.key().equals("worker.level-coins-needed") ? Target.level(ExpertLevel.STAR) : Target.GLOBAL;
			ConfigContext at = target == Target.GLOBAL ? ConfigContext.GLOBAL
					: ConfigContext.GLOBAL.withLevel(ExpertLevel.STAR.name());
			String value = another(s);
			assertThat((Object) s.parse(value)).as("%s needs a different test value", s.key())
					.isNotEqualTo(s.fallback(at));
			for (Setting.ScopeType type : Setting.ScopeType.values()) {
				if (!s.scopes().contains(type)) {
					assertThatThrownBy(() -> config.draft(maker, s.key(), scoped(type), value, later, "scope"))
							.as("%s cannot be set per %s", s.key(), type).isInstanceOf(ApiException.class);
				}
			}
			UUID id = config.draft(maker, s.key(), target, value, later, "audit");
			config.submit(maker, id);
			if (s.isSensitive()) {
				assertThatThrownBy(() -> config.approve(maker, id, null, true)).as(s.key())
						.hasMessageContaining("second administrator");
			}
			if (s.appImpact() != null) {
				assertThatThrownBy(() -> config.approve(checker, id, null, false)).as(s.key())
						.hasMessageContaining("apps are ready");
			}
			try {
				config.approve(checker, id, null, true);
			} catch (ApiException needsOtherSettings) {
				conflicting.add(s.key());
				config.withdraw(maker, id);
				continue;
			}
			Setting<?> same = s;
			assertThat((Object) config.current().get(same, at)).as("%s starts later, not now", s.key())
					.isEqualTo(s.fallback(at));
			assertThat((Object) config.at(later.plusSeconds(60)).get(same, at)).as(s.key()).isEqualTo(s.parse(value));
			assertThat(config.history(s.key(), target).get(0)).as(s.key()).containsEntry("id", id)
					.containsEntry("state", "SCHEDULED").containsEntry("newValue", value);

			UUID back = config.rollback(maker, id, "audit undo");
			config.submit(maker, back);
			config.approve(checker, back, null, true);
			assertThat((Object) config.at(later.plusSeconds(60)).get(same, at)).as("%s rolled back", s.key())
					.isEqualTo(s.fallback(at));
		}
		// These cannot be switched on alone: each needs a business value to be decided first.
		assertThat(conflicting).containsExactlyInAnyOrder("pricing.model", "pricing.travel-slabs",
				"cancellation.policy");
	}

	@Test
	void concurrentApprovalsAndSubmissionsLetOnlyOneThrough() throws Exception {
		admins();
		Instant later = Instant.now().plus(Duration.ofDays(500));
		String key = "tips.window-days";
		UUID first = config.draft(maker, key, Target.GLOBAL, "5", later, "a");
		UUID second = config.draft(maker, key, Target.GLOBAL, "6", later, "b");
		assertThat(together(List.<Callable<Boolean>>of(() -> attempt(() -> config.submit(maker, first)),
				() -> attempt(() -> config.submit(maker, second))))).containsExactlyInAnyOrder(true, false);
		UUID pending = jdbc.queryForObject("select id from config_versions where setting_key = ? "
				+ "and status = 'PENDING_APPROVAL'", UUID.class, key);
		Callable<Boolean> approve = () -> attempt(() -> config.approve(checker, pending, null, true));
		assertThat(together(List.of(approve, approve, approve))).containsExactlyInAnyOrder(true, false, false);
		UUID back = config.rollback(maker, pending, "undo");
		config.submit(maker, back);
		config.approve(checker, back, null, true);
	}

	// ---------------------------------------------------------------- behaviour: quotes and booking terms

	@Test
	void pricingPayAndPolicySettingsChangeWhatABookingFreezes() {
		ZoneAt zone = zone();
		LocalDate saturday = schedule.today().plusDays(1).with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY));
		Instant peak = saturday.atTime(8, 0).atZone(schedule.zone()).toInstant();
		String day = saturday.toString();
		String hourly = "pricing.model=HOURLY;pricing.hourly-paise=20000";
		String travel = "pricing.travel-slabs=50:3000;pricing.travel-reference=ZONE_CENTRE;pricing.travel-worker-share-bp=0";
		Map<String, String[]> cases = new LinkedHashMap<>(); // setting -> {base overrides, change}
		for (String change : List.of("pricing.schedule-option-prices=60:19900", "pricing.platform-fee-paise=2500",
				"pricing.tax-mode=INCLUSIVE", "pricing.service-tax-bp=1000", "pricing.fee-tax-bp=500",
				"pricing.minimum-charge-paise=90000", "pricing.peak-surcharge-paise=7700",
				"pricing.peak-windows=0-1", "pricing.weekend-surcharge-paise=1500", "pricing.surge-bp=1000",
				"pricing.gateway-expense-bp=200", "pay.model=PLATFORM_PERCENT", "pay.platform-commission-bp=2500",
				"pay.platform-fixed-paise=3000", "pay.worker-hourly-paise=9000", "pay.level-weekday-hourly-paise=20000",
				"pay.level-weekend-hourly-paise=22000", "offers.discount-funding=PLATFORM",
				"cancellation.fee-paise=4200", "cancellation.free-before-minutes=90", "cancellation.arrived-fee-bp=5000",
				"cancellation.approved-before-assignment-fee-paise=1000",
				"cancellation.approved-after-acceptance-fee-paise=2000", "cancellation.approved-free-before-minutes=45",
				"cancellation.approved-arrived-fee-bp=2500", "cancellation.customer-no-show-wait-minutes=25",
				"cancellation.customer-no-show-charge-bp=2500", "cancellation.worker-no-show-wait-minutes=25",
				"cancellation.complaint-window-hours=72", "cancellation.fee-worker-share-bp=3000",
				"booking.max-extra-minutes=60", "booking.reschedule-limit=3", "visit.completion-code-required=true")) {
			cases.put(change.substring(0, change.indexOf('=')), new String[] { "", change });
		}
		cases.put("pricing.model", new String[] { "pricing.hourly-paise=20000", "pricing.model=HOURLY" });
		cases.put("pricing.hourly-paise", new String[] { hourly, "pricing.hourly-paise=30000" });
		cases.put("pricing.festival-dates", new String[] { "pricing.festival-surcharge-paise=5000",
				"pricing.festival-dates=" + day });
		cases.put("pricing.festival-surcharge-paise", new String[] { "pricing.festival-dates=" + day,
				"pricing.festival-surcharge-paise=5000" });
		cases.put("pricing.travel-slabs", new String[] {
				"pricing.travel-reference=ZONE_CENTRE;pricing.travel-worker-share-bp=0", "pricing.travel-slabs=50:3000" });
		cases.put("pricing.travel-reference", new String[] { travel, "pricing.travel-reference=NONE" });
		cases.put("pricing.travel-worker-share-bp", new String[] { travel, "pricing.travel-worker-share-bp=10000" });
		cases.put("cancellation.policy", new String[] { "cancellation.approved-before-assignment-fee-paise=0;"
				+ "cancellation.approved-after-acceptance-fee-paise=0", "cancellation.policy=APPROVED" });

		ConfigSnapshot now = config.current();
		cases.forEach((key, pair) -> {
			Map<String, String> base = parse(pair[0]);
			Map<String, String> after = new LinkedHashMap<>(base);
			after.putAll(parse(pair[1]));
			assertThat(quote(now.with(after), zone, peak)).as(key).isNotEqualTo(quote(now.with(base), zone, peak));
		});

		for (String limit : List.of("booking.min-minutes=90", "booking.max-minutes=45")) {
			assertThatThrownBy(() -> quote(now.with(parse(limit)), zone, peak)).as(limit)
					.isInstanceOf(ApiException.class);
		}
		long instant = pricing.basePrice(now.with(parse("pricing.instant-option-prices=60:12300")),
				ConfigContext.GLOBAL, "INSTANT", 60)[0];
		long extend = pricing.basePrice(now.with(parse("pricing.extend-option-prices=15:4500")),
				ConfigContext.GLOBAL, "EXTEND", 15)[0];
		assertThat(List.of(instant, extend)).containsExactly(12300L, 4500L);
	}

	@Test
	void scheduleSettingsChangeTheSlotsOffered() {
		LocalDate day = schedule.today().plusDays(2);
		ConfigSnapshot now = config.current();
		var shipped = schedule.slots(now, ConfigContext.GLOBAL, day);
		for (String change : List.of("booking.slot-interval-minutes=60", "booking.first-slot-minute=600",
				"booking.last-slot-minute=900", "booking.bookable-days=1")) {
			assertThat(schedule.slots(now.with(parse(change)), ConfigContext.GLOBAL, day)).as(change)
					.hasSizeLessThan(shipped.size());
		}
		LocalDate tomorrow = schedule.today().plusDays(1);
		assertThat(schedule.slots(now.with(parse("booking.same-day-lead-minutes=1440")), ConfigContext.GLOBAL,
				schedule.today())).isEmpty();
		assertThat(schedule.slots(now, ConfigContext.GLOBAL, tomorrow)).isNotEmpty();
		// A one hour window that never includes the current hour, whenever the test runs.
		int hour = Instant.now().atZone(schedule.zone()).getHour();
		String shut = "booking.enforce-operating-hours=true;" + (hour < 12
				? "booking.opens-at-hour=20;booking.closes-at-hour=21"
				: "booking.opens-at-hour=1;booking.closes-at-hour=2");
		assertThatThrownBy(() -> schedule.requireOpenNow(now.with(parse(shut)), ConfigContext.GLOBAL))
				.isInstanceOf(ApiException.class);
	}

	// ---------------------------------------------------------------- behaviour: live requests

	@Test
	void switchesStopNewWorkWithoutTouchingTheRest() {
		Login customer = customer();
		String instant = "{\"kind\":\"INSTANT\",\"serviceTitle\":\"Cleaning\",\"minutes\":60}";
		for (String key : List.of("booking.instant-enabled", "booking.service-available", "app.new-bookings-enabled")) {
			set(key, "false");
			money("/bookings", customer, instant).fails(409, "SLOT_UNAVAILABLE");
			removeOverrides();
		}
		// Required unless an administrator turns it off, for the quote as much as for the booking.
		Login unlocated = customerWithoutLocation();
		post("/bookings/quote", unlocated, instant).fails(409, "SLOT_UNAVAILABLE");
		money("/bookings", unlocated, instant).fails(409, "SLOT_UNAVAILABLE");
		set("zones.require-coordinates", "false");
		money("/bookings", unlocated, instant).ok();
		removeOverrides();
		set("payments.wallet-top-up-enabled", "false");
		money("/wallet/topups", customer, "{\"amount\":100,\"payment\":{\"method\":\"UPI\",\"upiApp\":\"gpay\"}}")
				.fails(409, "INVALID_STATE");
		removeOverrides();
		money("/bookings", customer, instant).ok();

		set("app.registration-enabled", "false");
		String phone = randomPhone();
		String code = requestOtp(phone);
		post("/auth/verify-otp", null, "{\"phone\":\"" + phone + "\",\"otp\":\"" + code
				+ "\",\"name\":\"New Person\"}").fails(403, "FORBIDDEN");
		String worker = randomPhone();
		post("/auth/worker/verify-otp", null, "{\"phone\":\"" + worker + "\",\"otp\":\"" + requestOtp(worker) + "\"}")
				.fails(403, "FORBIDDEN");
	}

	@Test
	void walletBonusAndPaymentWindowAreRead() {
		set("payments.top-up-bonus-threshold-paise", "10000");
		set("payments.top-up-bonus-percent", "10");
		Login customer = customer();
		topUp(customer, 100);
		assertThat(get("/wallet", customer).number("$.data.bonus")).isEqualTo(10);

		set("booking.payment-window-minutes", "5");
		String booking = instantBooking(customer, null);
		jdbc.update("update bookings set created_at = now() - interval '6 minutes' where id = ?", UUID.fromString(booking));
		maintenance.run();
		assertThat((String) get("/bookings/" + booking, customer).at("$.data.status")).isEqualTo("CANCELLED");
	}

	@Test
	void theAppsCanReadPublicSettingsWithoutSigningIn() {
		Reply before = get("/app/config", null).ok();
		assertThat((String) before.at("$.data.minCustomerVersion")).isEmpty();
		set("app.min-customer-version", "1.4.0");
		set("app.min-worker-version", "1.2.0");
		set("app.update-mandatory", "true");
		set("app.terms-version", "2027-01");
		set("app.privacy-version", "2027-02");
		set("safety.emergency-contact", "1800-000-000");
		set("app.feature-flags", "tips,chat");
		Reply after = get("/app/config", null).ok();
		// The whole answer, so that nothing internal can slip into this public one.
		Map<String, Object> expected = new HashMap<>(Map.of(
				"minCustomerVersion", "1.4.0", "minWorkerVersion", "1.2.0", "updateMandatory", true,
				"termsVersion", "2027-01", "privacyVersion", "2027-02", "emergencyContact", "1800-000-000",
				"featureFlags", "tips,chat", "newBookingsEnabled", true, "registrationEnabled", true,
				"tips", before.<Map<String, Object>>at("$.data.tips")));
		expected.put("maintenance", false);
		expected.put("safetyCheckInMinutes", null);
		assertThat(after.<Map<String, Object>>at("$.data")).containsExactlyInAnyOrderEntriesOf(expected);
	}

	@Test
	void dashboardThresholdsDecideWhatIsCounted() {
		Login admin = admin();
		Login expert = onlineExpert(admin);
		jdbc.update("insert into safety_events (expert_id, kind, created_at) values (?, 'SOS', now() - interval '3 hours')",
				expert.id());
		jdbc.update("update kyc_documents set reviewed_at = now() - interval '360 days' where expert_id = ?", expert.id());
		Reply wide = get("/admin/dashboard", admin).ok();
		set("safety.escalation-hours", "1");
		set("notifications.document-expiry-reminder-days", "1");
		Reply narrow = get("/admin/dashboard", admin).ok();
		assertThat(narrow.number("$.data.now.safetyEventsPastEscalation"))
				.isGreaterThan(wide.number("$.data.now.safetyEventsPastEscalation"));
		assertThat(narrow.number("$.data.now.documentsExpiringSoon"))
				.isLessThan(wide.number("$.data.now.documentsExpiringSoon"));
		assertThat(wide.<Map<String, Object>>at("$.data.now")).containsKeys("complaintsPastEscalation",
				"lateArrivals", "workersBelowRating");
	}

	@Test
	void payoutMinimumReviewThresholdAndRefundLimitAreEnforced() {
		Login admin = admin();
		Login expert = onlineExpert(admin);
		money("/admin/experts/" + expert.id() + "/earnings", admin, "{\"type\":\"INCENTIVE\",\"amount\":5000}").ok();
		put("/experts/me/payout-account", expert, "{\"kind\":\"UPI\",\"upiId\":\"meena@okbank\"}").ok();
		set("payout.minimum-paise", "20000");
		set("payout.suspicious-review-threshold-paise", "100000");
		money("/admin/experts/" + expert.id() + "/payouts", admin, "{\"amount\":100}").fails(409, "INVALID_STATE");
		money("/experts/me/payouts/early", expert, "{\"amount\":100}").fails(409, "INVALID_STATE");
		String small = money("/admin/experts/" + expert.id() + "/payouts", admin, "{\"amount\":500}").ok().at("$.data.id");
		put("/admin/payouts/" + small, admin, "{\"status\":\"paid\"}").ok();
		String large = money("/admin/experts/" + expert.id() + "/payouts", admin, "{\"amount\":1000}").ok().at("$.data.id");
		put("/admin/payouts/" + large, admin, "{\"status\":\"paid\"}").fails(409, "INVALID_STATE");
	}

	@Test
	void anExpertsShareOfACancellationFeeIsFrozenAndPaidOnce() {
		quietDispatch();
		set("cancellation.fee-worker-share-bp", "5000");
		Login expert = onlineExpert(admin());
		Login customer = customer();
		topUp(customer, 600);
		String booking = instantBooking(customer, expert);
		removeOverrides(); // the booking keeps what was agreed
		payByWallet(customer, booking).ok();
		String offer = get("/experts/me/offers/current", expert).at("$.data.offerId");
		post("/experts/me/offers/" + offer + "/accept", expert, null).ok();
		post("/bookings/" + booking + "/cancel", customer, null).ok();
		post("/bookings/" + booking + "/cancel", customer, null).fails(409, "INVALID_STATE");

		long fee = jdbc.queryForObject("select cancel_fee_paise from bookings where id = ?", Long.class,
				UUID.fromString(booking));
		assertThat(fee).isPositive();
		assertThat(jdbc.queryForList("select amount_paise from earning_entries where booking_id = ?", Long.class,
				UUID.fromString(booking))).containsExactly((fee + 1) / 2);
	}

	// ---------------------------------------------------------------- helpers

	private record ZoneAt(double latitude, double longitude) {
	}

	/** A place far from other test zones, with a travel reference 3 km from the visit. */
	private ZoneAt zone() {
		String name = "Audit " + key().substring(0, 8);
		double latitude = 10 + Math.random();
		double longitude = 70 + Math.random();
		jdbc.update("insert into service_zones (name, city, latitude, longitude, radius_km) values (?, 'Auditpur', ?, ?, 10)",
				name, latitude, longitude);
		return new ZoneAt(latitude + 0.03, longitude);
	}

	private String quote(ConfigSnapshot snapshot, ZoneAt zone, Instant start) {
		var where = pricing.context("Cleaning", zone.latitude(), zone.longitude());
		var priced = pricing.price(snapshot, where, false, 60, start, zone.latitude(), zone.longitude(), list -> 0);
		return priced.quote() + " " + priced.terms().price() + priced.terms().pay() + priced.terms().policy();
	}

	private static Map<String, String> parse(String overrides) {
		Map<String, String> out = new LinkedHashMap<>();
		for (String part : overrides.split(";")) {
			if (!part.isEmpty()) {
				out.put(part.substring(0, part.indexOf('=')), part.substring(part.indexOf('=') + 1));
			}
		}
		return out;
	}

	private static List<String> badValues(Setting<?> s) {
		return switch (String.valueOf(s.type())) {
			case "integer" -> {
				Matcher m = RANGE.matcher(s.rule());
				assertThat(m.find()).isTrue();
				yield List.of("", "abc", "1.5", String.valueOf(Long.parseLong(m.group(1)) - 1),
						String.valueOf(Long.parseLong(m.group(2)) + 1), "99999999999999");
			}
			case "boolean" -> List.of("", "yes", "TRUE", "1");
			case "choice" -> List.of("", "NOPE", "1");
			case "text" -> s.key().equals("offers.first-booking-coupon") || s.key().equals("payout.frequency")
					? List.of("x".repeat(600), "lower case")
					: List.of("", "   ", "x".repeat(600));
			case "list" -> List.of("nonsense", "1:2:3:4", "'; drop table bookings; --");
			default -> throw new AssertionError(s.key() + " has no declared type: " + s.type());
		};
	}

	/** A valid value that differs from the shipped one. */
	private String another(Setting<?> s) {
		Map<String, String> fixed = Map.ofEntries(Map.entry("worker.level-coins-needed", "90000"),
				Map.entry("booking.min-minutes", "45"), Map.entry("booking.max-minutes", "400"),
				Map.entry("booking.first-slot-minute", "450"), Map.entry("booking.last-slot-minute", "1200"),
				Map.entry("allocation.initial-radius-km", "2"), Map.entry("allocation.expanded-radius-km", "6"),
				Map.entry("pricing.instant-option-prices", "60:12300"),
				Map.entry("pricing.schedule-option-prices", "60:12300"),
				Map.entry("pricing.extend-option-prices", "15:4500"), Map.entry("pricing.peak-windows", "600-660"),
				Map.entry("pricing.festival-dates", "2027-10-29"), Map.entry("pricing.travel-slabs", "5:2000"),
				Map.entry("allocation.weights", "20,20,20,20,20"), Map.entry("offers.first-booking-coupon", "WELCOME1"),
				Map.entry("worker.high-risk-services", "Baby care,Elder care,Cleaning"),
				Map.entry("worker.strict-onboarding", "true"), Map.entry("payout.frequency", "MONTHLY"));
		if (fixed.containsKey(s.key())) {
			return fixed.get(s.key());
		}
		Object shipped = s.fallback(ConfigContext.GLOBAL);
		if (shipped instanceof Boolean flag) {
			return String.valueOf(!flag);
		}
		if (shipped instanceof Enum<?> e) {
			for (Object other : e.getDeclaringClass().getEnumConstants()) {
				if (other != e) {
					return ((Enum<?>) other).name();
				}
			}
		}
		if (shipped instanceof Integer number) {
			Matcher m = RANGE.matcher(s.rule());
			assertThat(m.find()).isTrue();
			return String.valueOf(number < Integer.parseInt(m.group(2)) ? number + 1 : number - 1);
		}
		return "Audit value";
	}

	private static Target scoped(Setting.ScopeType type) {
		return switch (type) {
			case CITY -> Target.city("Mumbai");
			case ZONE -> Target.zone(UUID.randomUUID());
			case CATEGORY -> Target.category("Cleaning");
			case SERVICE -> Target.service("Cleaning");
			case LEVEL -> Target.level(ExpertLevel.SEED);
			case WORKER -> Target.worker(UUID.randomUUID());
		};
	}

	private static boolean attempt(Runnable action) {
		try {
			action.run();
			return true;
		} catch (RuntimeException refused) {
			return false;
		}
	}

	private void admins() {
		if (maker == null) {
			maker = newAdmin();
			checker = newAdmin();
		}
	}

	private UUID newAdmin() {
		return jdbc.queryForObject("insert into users (id, phone_e164, full_name, role) values (gen_random_uuid(), ?, 'Config admin', 'ADMIN') "
				+ "returning id", UUID.class, "+91" + randomPhone());
	}

	private void apply(String key, String value) {
		admins();
		UUID id = config.draft(maker, key, Target.GLOBAL, value, null, "test");
		config.submit(maker, id);
		config.approve(checker, id, null, true);
	}

	private void set(String key, String value) {
		apply(key, value);
		changed.add(key);
	}
}
