package com.helper_backend.modules;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.helper_backend.IntegrationTestSupport;
import com.helper_backend.common.exception.ApiException;
import com.helper_backend.modules.admin.service.AdminAuthService;
import com.helper_backend.modules.booking.service.BookingMaintenanceJob;
import com.helper_backend.modules.booking.service.ScheduleRules;
import com.helper_backend.modules.configuration.ConfigurationService;
import com.helper_backend.modules.configuration.ConfigurationService.Target;
import com.helper_backend.modules.configuration.SettingCatalog;
import com.helper_backend.modules.helper.domain.ExpertLevel;
import com.helper_backend.modules.notification.NotificationService;
import com.helper_backend.modules.notification.NotificationTemplates;
import com.helper_backend.modules.safety.SafetyService;

/**
 * Changes one setting at a time through the real approval cycle and checks that the running application
 * then behaves differently. Where waiting would be needed, the stored time of a row is moved back.
 */
class SettingBehaviourIntegrationTest extends IntegrationTestSupport {

	@Autowired
	private ConfigurationService config;
	@Autowired
	private BookingMaintenanceJob maintenance;
	@Autowired
	private NotificationService notifications;
	@Autowired
	private SafetyService safety;
	@Autowired
	private AdminAuthService adminAuth;
	@Autowired
	private ScheduleRules schedule;
	@Autowired
	private SettingCatalog catalog;

	private record Change(String key, Target target) {
	}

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

	// ---------------------------------------------------------------- who is offered a visit

	@Test
	void searchRadiusExpansionAndLocationAgeDecideWhoIsOffered() {
		quietDispatch();
		Login expert = onlineExpert(admin());
		String booking = paidBooking(customerWithMoney(), null);
		jdbc.update("update bookings set latitude = 12.0, longitude = 77.0 where id = ?::uuid", booking);
		place(expert, 12.036, 0); // about 4 km away

		assertThat(offer(expert)).as("4 km is outside the first 3 km").isNull();
		set("allocation.initial-radius-km", "5");
		assertThat(offer(expert)).isEqualTo(booking);
		forgetOffers(booking);
		removeOverrides();

		set("allocation.expand-after-seconds", "10");
		jdbc.update("update bookings set updated_at = now() - interval '30 seconds' where id = ?::uuid", booking);
		assertThat(offer(expert)).as("widened to 5 km after 10 seconds").isEqualTo(booking);
		forgetOffers(booking);
		set("allocation.expanded-radius-km", "3");
		assertThat(offer(expert)).as("widened area no longer reaches 4 km").isNull();
		removeOverrides();

		jdbc.update("update bookings set updated_at = now() where id = ?::uuid", booking);
		place(expert, 12.036, 120); // two minutes old: not trusted with the shipped 60 seconds
		assertThat(offer(expert)).isEqualTo(booking);
		forgetOffers(booking);
		set("allocation.location-fresh-seconds", "600");
		assertThat(offer(expert)).isNull();
	}

	@Test
	void headStartLeadTimeOfferLifeAndDailyLimitAreUsed() {
		quietDispatch();
		Login admin = admin();
		Login preferred = onlineExpert(admin);
		Login other = onlineExpert(admin);
		String booking = paidBooking(customerWithMoney(), preferred);
		assertThat(offer(other)).as("the chosen expert goes first").isNull();
		set("allocation.preferred-head-start-seconds", "0");
		set("allocation.offer-ttl-seconds", "15");
		assertThat(offer(other)).isEqualTo(booking);
		assertThat(jdbc.queryForObject("select extract(epoch from expires_at - now())::int from job_offers "
				+ "where booking_id = ?::uuid and expert_id = ?", Integer.class, booking, other.id())).isBetween(1, 15);
		forgetOffers(booking);
		removeOverrides();

		jdbc.update("update bookings set start_at = now() + interval '3 hours', preferred_expert_id = null "
				+ "where id = ?::uuid", booking);
		set("allocation.dispatch-lead-minutes", "60");
		assertThat(offer(other)).as("three hours ahead is too early for a one hour lead").isNull();
		set("allocation.dispatch-lead-minutes", "240");
		assertThat(offer(other)).isEqualTo(booking);
		forgetOffers(booking);
		removeOverrides();

		jdbc.update("update bookings set start_at = now() where id = ?::uuid", booking);
		String earlier = paidBooking(customerWithMoney(), null);
		jdbc.update("update bookings set status = 'COMPLETED', expert_id = ?, completed_at = now() where id = ?::uuid",
				other.id(), earlier);
		set("allocation.max-daily-minutes", "90");
		assertThat(offer(other)).as("60 worked plus 60 offered is over 90").isNull();
		set("allocation.max-daily-minutes", "180");
		assertThat(offer(other)).isEqualTo(booking);
	}

	@Test
	void rankingFollowsTheConfiguredWeights() {
		quietDispatch();
		Login admin = admin();
		Login near = onlineExpert(admin);
		Login liked = onlineExpert(admin);
		Login customer = customerWithMoney();
		String rated = paidBooking(customer, null);
		jdbc.update("update bookings set status = 'COMPLETED', expert_id = ?, completed_at = now() where id = ?::uuid",
				liked.id(), rated);
		jdbc.update("insert into booking_ratings (booking_id, stars) values (?::uuid, 5)", rated);
		String waiting = paidBooking(customer, null);
		jdbc.update("update bookings set latitude = 12.0, longitude = 77.0 where id = ?::uuid", waiting);
		place(near, 12.001, 0);
		place(liked, 12.036, 0);

		set("allocation.weights", "0,100,0,0,0");
		List<String> byDistance = get("/admin/bookings/" + waiting + "/candidates", admin).ok().at("$.data[*].expertId");
		set("allocation.weights", "0,0,100,0,0");
		List<String> byRating = get("/admin/bookings/" + waiting + "/candidates", admin).ok().at("$.data[*].expertId");
		assertThat(byDistance).containsExactly(near.id().toString(), liked.id().toString());
		assertThat(byRating).containsExactly(liked.id().toString(), near.id().toString());
	}

	@Test
	void defaultArrivalTimeAndBothWaitingLimitsAreUsed() {
		quietDispatch();
		set("allocation.default-eta-minutes", "45");
		String booking = paidBooking(customerWithMoney(), null);
		assertThat(jdbc.queryForObject("select eta_minutes from bookings where id = ?::uuid", Integer.class, booking))
				.isEqualTo(45);

		jdbc.update("update bookings set updated_at = now() - interval '90 seconds' where id = ?::uuid", booking);
		maintenance.run();
		assertThat(status(booking)).as("shipped allocation wait is 300 seconds").isEqualTo("CONFIRMED");
		set("allocation.timeout-seconds", "60");
		maintenance.run();
		assertThat(status(booking)).isEqualTo("CANCELLED");

		String late = paidBooking(customerWithMoney(), null);
		jdbc.update("update bookings set start_at = now() - interval '15 minutes' where id = ?::uuid", late);
		set("booking.unassigned-timeout-minutes", "30");
		maintenance.run();
		assertThat(status(late)).isEqualTo("CONFIRMED");
		set("booking.unassigned-timeout-minutes", "10");
		maintenance.run();
		assertThat(status(late)).isEqualTo("CANCELLED");
	}

	@Test
	void scheduledBookingsCanBeSwitchedOffAlone() {
		Login customer = customerWithMoney();
		set("booking.scheduled-enabled", "false");
		money("/bookings", customer, scheduledBody()).fails(409, "SLOT_UNAVAILABLE");
		instantBooking(customer, null);
		removeOverrides();
		money("/bookings", customer, scheduledBody()).ok();
	}

	// ---------------------------------------------------------------- coupons and tips

	@Test
	void theCouponFloorAndTheAutomaticFirstBookingCouponAreApplied() {
		String code = "ALL" + key().substring(0, 8).toUpperCase().replace("-", "");
		put("/admin/coupons", admin(), "{\"code\":\"" + code + "\",\"percent\":100,\"minService\":0,"
				+ "\"firstBookingOnly\":false,\"perUserLimit\":5,\"active\":true}").ok();
		String typed = "{\"kind\":\"INSTANT\",\"serviceTitle\":\"Cleaning\",\"minutes\":60,\"couponCode\":\"" + code
				+ "\"}";
		long shipped = discount(money("/bookings", customer(), typed).ok().at("$.data.id"));
		set("offers.coupon-floor-paise", "5000");
		long floored = discount(money("/bookings", customer(), typed).ok().at("$.data.id"));
		assertThat(shipped - floored).isEqualTo(4900); // the floor moved from 1 rupee to 50

		assertThat(discount(instantBooking(customer(), null))).isZero();
		set("offers.first-booking-coupon", code);
		assertThat(discount(instantBooking(customer(), null))).isEqualTo(floored);
	}

	@Test
	void tipLimitsAndTipWindowAreEnforced() {
		quietDispatch();
		Login expert = onlineExpert(admin());
		Login customer = customerWithMoney();
		String booking = completedVisit(customer, expert);
		String tip = "{\"amount\":50,\"payment\":{\"method\":\"WALLET\"}}";

		set("tips.min-paise", "10000");
		money("/bookings/" + booking + "/tip", customer, tip).fails(400, "VALIDATION_FAILED");
		removeOverrides();
		set("tips.max-paise", "4000");
		money("/bookings/" + booking + "/tip", customer, tip).fails(400, "VALIDATION_FAILED");
		removeOverrides();
		jdbc.update("update bookings set completed_at = now() - interval '3 days' where id = ?::uuid", booking);
		set("tips.window-days", "2");
		money("/bookings/" + booking + "/tip", customer, tip).fails(409, "INVALID_STATE");
		removeOverrides();
		money("/bookings/" + booking + "/tip", customer, tip).ok();
	}

	// ---------------------------------------------------------------- worker pay

	@Test
	void workerPayFollowsTheConfiguredModel() {
		quietDispatch();
		Login expert = onlineExpert(admin());
		set("pay.level-weekday-hourly-paise", "20000");
		set("pay.level-weekend-hourly-paise", "20000");
		assertThat(offeredPay(expert, null)[0]).isEqualTo(20000);
		removeOverrides();
		// Set for one service only: other tests leave future-dated global values behind.
		Target cleaning = Target.service("Cleaning");
		set("pay.worker-hourly-paise", cleaning, "9000");
		set("pay.model", cleaning, "WORKER_HOURLY");
		assertThat(offeredPay(expert, null)[0]).isEqualTo(9000);
		set("pay.platform-fixed-paise", cleaning, "3000");
		set("pay.model", cleaning, "PLATFORM_FIXED");
		long[] fixed = offeredPay(expert, null);
		assertThat(fixed[0]).isEqualTo(fixed[1] - 3000);
		set("pay.model", cleaning, "PLATFORM_PERCENT");
		set("pay.platform-commission-bp", cleaning, "2500");
		long[] percent = offeredPay(expert, null);
		assertThat(percent[0]).isEqualTo(percent[1] * 3 / 4);

		// Who pays for a discount: the expert's share is worked out before or after it.
		String code = "OFF" + key().substring(0, 8).toUpperCase();
		put("/admin/coupons", admin(), "{\"code\":\"" + code + "\",\"flat\":20,\"minService\":0,"
				+ "\"firstBookingOnly\":false,\"perUserLimit\":5,\"active\":true}").ok();
		set("pay.platform-commission-bp", cleaning, "0");
		long[] shared = offeredPay(expert, code);
		set("offers.discount-funding", "PLATFORM");
		long[] platform = offeredPay(expert, code);
		assertThat(platform[0] - shared[0]).isEqualTo(2000);
	}

	/** What the expert is offered for a new 60 minute visit, and the service price of that visit. */
	private long[] offeredPay(Login expert, String coupon) {
		jdbc.update("update bookings set status = 'CANCELLED' where status = 'CONFIRMED'");
		jdbc.update("update job_offers set status = 'EXPIRED' where status = 'PENDING'");
		Login customer = customerWithMoney();
		String booking = money("/bookings", customer, "{\"kind\":\"INSTANT\",\"serviceTitle\":\"Cleaning\",\"minutes\":60"
				+ (coupon == null ? "" : ",\"couponCode\":\"" + coupon + "\"") + "}").ok().at("$.data.id");
		payByWallet(customer, booking).ok();
		assertThat(offer(expert)).isEqualTo(booking);
		return new long[] {
				jdbc.queryForObject("select pay_paise from job_offers where booking_id = ?::uuid and expert_id = ?",
						Long.class, booking, expert.id()),
				jdbc.queryForObject("select service_paise from bookings where id = ?::uuid", Long.class, booking) };
	}

	// ---------------------------------------------------------------- nothing left out

	/** Which test proves each setting. Adding a setting without a proof fails the build. */
	private static final String PROOF = """
			ConfigurationAuditIntegrationTest#pricingPayAndPolicySettingsChangeWhatABookingFreezes pricing.model pricing.hourly-paise pricing.instant-option-prices pricing.schedule-option-prices pricing.extend-option-prices pricing.platform-fee-paise pricing.tax-mode pricing.service-tax-bp pricing.fee-tax-bp pricing.minimum-charge-paise pricing.peak-surcharge-paise pricing.peak-windows pricing.weekend-surcharge-paise pricing.festival-dates pricing.festival-surcharge-paise pricing.surge-bp pricing.travel-slabs pricing.travel-reference pricing.travel-worker-share-bp pricing.gateway-expense-bp booking.min-minutes booking.max-minutes
			ConfigurationAuditIntegrationTest#scheduleSettingsChangeTheSlotsOffered booking.slot-interval-minutes booking.first-slot-minute booking.last-slot-minute booking.bookable-days booking.same-day-lead-minutes booking.enforce-operating-hours booking.opens-at-hour booking.closes-at-hour
			ConfigurationAuditIntegrationTest#switchesStopNewWorkWithoutTouchingTheRest booking.instant-enabled booking.service-available app.new-bookings-enabled zones.require-coordinates payments.wallet-top-up-enabled app.registration-enabled
			ConfigurationAuditIntegrationTest#walletBonusAndPaymentWindowAreRead payments.top-up-bonus-threshold-paise payments.top-up-bonus-percent booking.payment-window-minutes
			ConfigurationAuditIntegrationTest#theAppsCanReadPublicSettingsWithoutSigningIn app.min-customer-version app.min-worker-version app.update-mandatory app.terms-version app.privacy-version app.feature-flags safety.emergency-contact
			ConfigurationAuditIntegrationTest#dashboardThresholdsDecideWhatIsCounted safety.escalation-hours notifications.document-expiry-reminder-days
			ConfigurationAuditIntegrationTest#payoutMinimumReviewThresholdAndRefundLimitAreEnforced payout.minimum-paise payout.suspicious-review-threshold-paise
			ConfigurationAuditIntegrationTest#anExpertsShareOfACancellationFeeIsFrozenAndPaidOnce cancellation.fee-worker-share-bp
			SettingBehaviourIntegrationTest#searchRadiusExpansionAndLocationAgeDecideWhoIsOffered allocation.initial-radius-km allocation.expanded-radius-km allocation.expand-after-seconds allocation.location-fresh-seconds
			SettingBehaviourIntegrationTest#headStartLeadTimeOfferLifeAndDailyLimitAreUsed allocation.preferred-head-start-seconds allocation.offer-ttl-seconds allocation.dispatch-lead-minutes allocation.max-daily-minutes
			SettingBehaviourIntegrationTest#rankingFollowsTheConfiguredWeights allocation.weights
			SettingBehaviourIntegrationTest#defaultArrivalTimeAndBothWaitingLimitsAreUsed allocation.default-eta-minutes allocation.timeout-seconds booking.unassigned-timeout-minutes
			SettingBehaviourIntegrationTest#scheduledBookingsCanBeSwitchedOffAlone booking.scheduled-enabled
			MobileIntegrationIntegrationTest#maintenanceStopsNewWorkButNotAVisitAlreadyBooked app.maintenance-mode
			MobileIntegrationIntegrationTest#featureFlagsSwitchOptionalFeaturesOnTheServerToo safety.check-in-interval-minutes
			SettingBehaviourIntegrationTest#theCouponFloorAndTheAutomaticFirstBookingCouponAreApplied offers.coupon-floor-paise offers.first-booking-coupon
			SettingBehaviourIntegrationTest#tipLimitsAndTipWindowAreEnforced tips.min-paise tips.max-paise tips.window-days
			SettingBehaviourIntegrationTest#workerPayFollowsTheConfiguredModel pay.model pay.platform-commission-bp pay.platform-fixed-paise pay.worker-hourly-paise pay.level-weekday-hourly-paise pay.level-weekend-hourly-paise offers.discount-funding
			SettingBehaviourIntegrationTest#theCurrentPolicyChargesTheConfiguredCancellationFees cancellation.fee-paise cancellation.arrived-fee-bp cancellation.free-before-minutes
			SettingBehaviourIntegrationTest#theApprovedPolicyChargesItsOwnFeesOnceSwitchedOn cancellation.policy cancellation.approved-before-assignment-fee-paise cancellation.approved-after-acceptance-fee-paise cancellation.approved-arrived-fee-bp cancellation.approved-free-before-minutes
			SettingBehaviourIntegrationTest#noShowWaitingTimesAndChargeAreEnforced cancellation.customer-no-show-wait-minutes cancellation.customer-no-show-charge-bp cancellation.worker-no-show-wait-minutes
			SettingBehaviourIntegrationTest#extensionLimitCompletionCodeAndComplaintWindowAreEnforced booking.max-extra-minutes visit.completion-code-required cancellation.complaint-window-hours
			SettingBehaviourIntegrationTest#theRescheduleLimitIsEnforced booking.reschedule-limit
			SettingBehaviourIntegrationTest#extraTimeWaitsForTheExpertWhenApprovalIsRequired visit.extension-approval-required
			SettingBehaviourIntegrationTest#anUnacknowledgedAlertBecomesOverdue safety.sos-acknowledge-minutes
			SettingBehaviourIntegrationTest#earlyPayoutShareStepTaxRatesAndAccountHoldAreUsed payout.early-percent payout.early-step-paise payout.tds-with-pan-bp payout.tds-without-pan-bp payout.destination-hold-hours
			SettingBehaviourIntegrationTest#refundsAboveTheLimitNeedFinanceOrASuperAdministrator payout.refund-approval-limit-paise
			SettingBehaviourIntegrationTest#documentRequirementsDecideWhoMayWork worker.police-required-for-all worker.strict-onboarding worker.document-valid-days
			SettingBehaviourIntegrationTest#sensitiveServicesNeedTheConfiguredReferences worker.min-references worker.high-risk-services
			SettingBehaviourIntegrationTest#coinsNeededDecideAnExpertsLevel worker.level-coins-needed
			SettingBehaviourIntegrationTest#lateArrivalAndLowRatingThresholdsChangeTheDashboard allocation.arrival-target-minutes safety.rating-review-threshold-tenths
			SettingBehaviourIntegrationTest#reminderAndOverdueTimesDecideWhenPeopleAreTold notifications.reminder-before-minutes safety.overdue-after-minutes
			""";

	@Test
	void everySettingIsProvenByATestOrIsDeclaredInactive() throws Exception {
		Map<String, String> proven = new HashMap<>();
		for (String line : PROOF.strip().split("\n")) {
			String[] words = line.strip().split(" ");
			String[] test = words[0].split("#");
			Class.forName("com.helper_backend.modules." + test[0]).getDeclaredMethod(test[1]);
			for (int i = 1; i < words.length; i++) {
				assertThat(proven.put(words[i], words[0])).as("%s listed twice", words[i]).isNull();
			}
		}
		NotificationTemplates.defaults().keySet().forEach(k -> proven.put(k, "everyMessageTemplateIsTheTextThatIsSent"));

		Set<String> active = new TreeSet<>();
		Set<String> inactive = new TreeSet<>();
		catalog.all().forEach(s -> (s.isEnforced() ? active : inactive).add(s.key()));
		assertThat(proven.keySet()).containsExactlyInAnyOrderElementsOf(active);
		assertThat(inactive).containsExactlyInAnyOrder("allocation.travel-buffer-minutes", "payout.frequency",
				"worker.referral-reward-paise", "worker.incentive-paise", "offers.customer-referral-reward-paise");
		try (Stream<Path> sources = Files.walk(Path.of("src/main/java"))) {
			for (Path file : sources.filter(p -> p.toString().endsWith(".java")
					&& !p.endsWith("SettingCatalog.java")).toList()) {
				assertThat(Files.readString(file)).as("%s reads a setting declared inactive", file)
						.doesNotContain(inactive.toArray(String[]::new));
			}
		}
	}

	// ---------------------------------------------------------------- terms a booking was made with

	@Test
	void theCurrentPolicyChargesTheConfiguredCancellationFees() {
		quietDispatch();
		Login admin = admin();
		set("cancellation.fee-paise", "4200");
		set("cancellation.arrived-fee-bp", "2000");
		Login expert = onlineExpert(admin);
		Login customer = customerWithMoney();
		String accepted = paidBooking(customer, expert);
		accept(expert, accepted);
		assertThat(cancelFee(customer, accepted)).isEqualTo(4200);

		String arrived = paidBooking(customer, expert);
		accept(expert, arrived);
		post("/experts/me/jobs/" + arrived + "/arrive", expert, null).ok();
		long total = total(arrived);
		assertThat(cancelFee(customer, arrived)).isEqualTo(total / 5);
		removeOverrides();

		String farAhead = scheduledAndPaid(customer);
		assertThat(cancelFee(customer, farAhead)).as("two days ahead is free").isZero();
		set("cancellation.free-before-minutes", "10080");
		String insideCutOff = scheduledAndPaid(customer);
		assertThat(cancelFee(customer, insideCutOff)).isPositive();
	}

	@Test
	void theApprovedPolicyChargesItsOwnFeesOnceSwitchedOn() {
		quietDispatch();
		Login expert = onlineExpert(admin());
		Login customer = customerWithMoney();
		// Set for one service only: other tests leave future-dated global values behind.
		Target cleaning = Target.service("Cleaning");
		set("cancellation.approved-before-assignment-fee-paise", cleaning, "1100");
		set("cancellation.approved-after-acceptance-fee-paise", cleaning, "2300");
		set("cancellation.approved-arrived-fee-bp", cleaning, "2500");
		set("cancellation.policy", cleaning, "APPROVED");

		assertThat(cancelFee(customer, paidBooking(customer, null))).isEqualTo(1100);
		String accepted = paidBooking(customer, expert);
		accept(expert, accepted);
		assertThat(cancelFee(customer, accepted)).isEqualTo(2300);
		String arrived = paidBooking(customer, expert);
		accept(expert, arrived);
		post("/experts/me/jobs/" + arrived + "/arrive", expert, null).ok();
		long total = total(arrived);
		assertThat(cancelFee(customer, arrived)).isEqualTo(total / 4);

		assertThat(cancelFee(customer, scheduledAndPaid(customer))).isZero();
		set("cancellation.approved-free-before-minutes", cleaning, "10080");
		assertThat(cancelFee(customer, scheduledAndPaid(customer))).isEqualTo(1100);
	}

	@Test
	void noShowWaitingTimesAndChargeAreEnforced() {
		quietDispatch();
		set("cancellation.customer-no-show-wait-minutes", "25");
		set("cancellation.customer-no-show-charge-bp", "2500");
		set("cancellation.worker-no-show-wait-minutes", "25");
		Login expert = onlineExpert(admin());
		Login customer = customerWithMoney();

		String away = paidBooking(customer, expert);
		accept(expert, away);
		post("/experts/me/jobs/" + away + "/arrive", expert, null).ok();
		String report = "/experts/me/jobs/" + away + "/customer-no-show";
		waited(away, "arrived_at", 20);
		post(report, expert, null).fails(409, "INVALID_STATE");
		waited(away, "arrived_at", 26);
		long total = total(away);
		post(report, expert, null).ok();
		assertThat(jdbc.queryForObject("select cancel_fee_paise from bookings where id = ?::uuid", Long.class, away))
				.isEqualTo(total / 4);

		String missing = paidBooking(customer, expert);
		accept(expert, missing);
		String complain = "/bookings/" + missing + "/worker-no-show";
		int eta = jdbc.queryForObject("select eta_minutes from bookings where id = ?::uuid", Integer.class, missing);
		waited(missing, "assigned_at", eta + 20);
		post(complain, customer, "{\"resolution\":\"REFUND\"}").fails(409, "INVALID_STATE");
		waited(missing, "assigned_at", eta + 26);
		post(complain, customer, "{\"resolution\":\"REFUND\"}").ok();
	}

	@Test
	void extensionLimitCompletionCodeAndComplaintWindowAreEnforced() {
		quietDispatch();
		set("booking.max-extra-minutes", "15");
		set("visit.completion-code-required", "true");
		set("cancellation.complaint-window-hours", "72");
		Login expert = onlineExpert(admin());
		Login customer = customerWithMoney();
		String booking = paidBooking(customer, expert);
		accept(expert, booking);
		start(customer, expert, booking);
		String extra = "{\"minutes\":15,\"payment\":{\"method\":\"WALLET\"}}";
		money("/bookings/" + booking + "/extend", customer, extra).ok();
		assertThat(money("/bookings/" + booking + "/extend", customer, extra).status()).isEqualTo(409);

		assertThat(finish(expert, booking, null).body()).contains("CODE_INVALID");
		String code = get("/bookings/" + booking, customer).at("$.data.checkOutOtp");
		finish(expert, booking, "{\"checkOutCode\":\"" + code + "\"}").ok();

		jdbc.update("update bookings set completed_at = now() - interval '48 hours' where id = ?::uuid", booking);
		complaint(customer, booking).ok();
		removeOverrides();
		String shipped = completedVisit(customer, expert);
		jdbc.update("update bookings set completed_at = now() - interval '48 hours' where id = ?::uuid", shipped);
		complaint(customer, shipped).fails(409, "INVALID_STATE");
	}

	@Test
	void extraTimeWaitsForTheExpertWhenApprovalIsRequired() {
		quietDispatch();
		set("visit.extension-approval-required", "true");
		Login expert = onlineExpert(admin());
		Login customer = customerWithMoney();
		String booking = paidBooking(customer, expert);
		accept(expert, booking);
		start(customer, expert, booking);
		String extend = "/bookings/" + booking + "/extend";
		String extra = "{\"minutes\":15,\"payment\":{\"method\":\"WALLET\"}}";
		String answer = "/experts/me/jobs/" + booking + "/extension";
		String charged = "select count(*) from payments where booking_id = ?::uuid and purpose = 'EXTENSION'";

		assertThat((String) money(extend, customer, extra).ok().at("$.data.approval")).isEqualTo("PENDING");
		money(extend, customer, extra).ok();
		assertThat(jdbc.queryForObject(charged, Long.class, booking)).as("nothing before the answer").isZero();
		assertThat((String) get("/experts/me/jobs/active", expert).at("$.data.extensionRequest.status"))
				.isEqualTo("PENDING");

		post(answer, expert, "{\"approve\":false}").ok();
		post(answer, expert, "{\"approve\":true}").fails(409, "INVALID_STATE");
		assertThat((String) get("/bookings/" + booking, customer).at("$.data.extensionRequest.status"))
				.isEqualTo("DECLINED");

		money(extend, customer, extra).ok();
		post(answer, expert, "{\"approve\":true}").ok();
		assertThat(get("/bookings/" + booking, customer).number("$.data.extraMinutes")).isZero();
		money(extend, customer, extra).ok();
		assertThat(get("/bookings/" + booking, customer).number("$.data.extraMinutes")).isEqualTo(15);
		assertThat(jdbc.queryForObject(charged, Long.class, booking)).isEqualTo(1);
		// The approval is spent: more time has to be asked for again.
		assertThat((String) money(extend, customer, extra).ok().at("$.data.approval")).isEqualTo("PENDING");
		assertThat(jdbc.queryForObject(charged, Long.class, booking)).isEqualTo(1);
	}

	@Test
	void anUnacknowledgedAlertBecomesOverdue() {
		Login admin = admin();
		Login expert = onlineExpert(admin);
		String event = post("/experts/me/sos", expert, "{}").ok().at("$.data.id");
		jdbc.update("update safety_events set created_at = now() - interval '3 minutes' where id = ?::uuid", event);
		String overdue = "$.data[?(@.id=='" + event + "')].overdue";
		assertThat((List<Boolean>) get("/admin/safety-events", admin).ok().at(overdue)).containsExactly(false);
		set("safety.sos-acknowledge-minutes", "2");
		assertThat((List<Boolean>) get("/admin/safety-events", admin).ok().at(overdue)).containsExactly(true);
		post("/admin/safety-events/" + event + "/resolve", admin, null).ok();
	}

	@Test
	void theRescheduleLimitIsEnforced() {
		Login customer = customerWithMoney();
		Instant otherSlot = slot(3);
		set("booking.reschedule-limit", "0");
		String none = scheduledAndPaid(customer);
		post("/bookings/" + none + "/reschedule", customer, "{\"startAt\":\"" + otherSlot + "\"}")
				.fails(409, "INVALID_STATE");
		removeOverrides();
		String one = scheduledAndPaid(customer);
		post("/bookings/" + one + "/reschedule", customer, "{\"startAt\":\"" + otherSlot + "\"}").ok();
	}

	// ---------------------------------------------------------------- payouts and refunds

	@Test
	void earlyPayoutShareStepTaxRatesAndAccountHoldAreUsed() {
		Login admin = admin();
		Login expert = onlineExpert(admin);
		money("/admin/experts/" + expert.id() + "/earnings", admin, "{\"type\":\"INCENTIVE\",\"amount\":1000}").ok();

		// 1,000 earned, no PAN: 20% tax leaves 800, of which 60% can be taken early.
		assertThat(earnings(expert, "$.data.earlyLimit")).isEqualTo(450); // 480 rounded down to steps of 50
		set("payout.early-step-paise", "10000");
		assertThat(earnings(expert, "$.data.earlyStep")).isEqualTo(100);
		assertThat(earnings(expert, "$.data.earlyLimit")).isEqualTo(400);
		removeOverrides();
		set("payout.early-percent", "100");
		assertThat(earnings(expert, "$.data.earlyLimit")).isEqualTo(800);
		removeOverrides();
		set("payout.tds-without-pan-bp", "1000");
		assertThat(earnings(expert, "$.data.month.remaining")).isEqualTo(900);
		removeOverrides();
		upload("/experts/me/documents/pan", expert, PNG).ok();
		put("/admin/kyc/" + expert.id() + "/pan", admin, "{\"status\":\"verified\"}").ok();
		assertThat(earnings(expert, "$.data.month.remaining")).isEqualTo(990);
		set("payout.tds-with-pan-bp", "500");
		assertThat(earnings(expert, "$.data.month.remaining")).isEqualTo(950);

		put("/experts/me/payout-account", expert, "{\"kind\":\"UPI\",\"upiId\":\"first@okbank\"}").ok();
		set("payout.destination-hold-hours", "48");
		put("/experts/me/payout-account", expert, "{\"kind\":\"UPI\",\"upiId\":\"second@okbank\"}").ok();
		assertThat(jdbc.queryForObject("select round(extract(epoch from hold_until - now()) / 3600)::int "
				+ "from payout_accounts where expert_id = ?", Integer.class, expert.id())).isEqualTo(48);
	}

	@Test
	void refundsAboveTheLimitNeedFinanceOrASuperAdministrator() {
		quietDispatch();
		Login expert = onlineExpert(admin());
		Login customer = customerWithMoney();
		String booking = completedVisit(customer, expert);
		UUID complaint = UUID.fromString(complaint(customer, booking).ok().at("$.data.id"));
		UUID support = adminAuth.create(randomPhone(), "s-" + key() + "@example.test", "Test-only-Passw0rd!", "SUPPORT");
		set("payout.refund-approval-limit-paise", "3000");
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> safety.resolve(support, complaint, true, "Sorry", 50))
				.isInstanceOf(ApiException.class).hasMessageContaining("super administrator");
		safety.resolve(support, complaint, true, "Sorry", 30);
	}

	// ---------------------------------------------------------------- onboarding and levels

	@Test
	void documentRequirementsDecideWhoMayWork() {
		Login admin = admin();
		Login expert = newExpert();
		put("/experts/me/profile", expert, "{\"name\":\"Meena Devi\",\"area\":\"Koramangala\",\"skills\":[\"mopping\"]}")
				.ok();
		for (String doc : List.of("aadhaar", "photo")) {
			upload("/experts/me/documents/" + doc, expert, PNG).ok();
			put("/admin/kyc/" + expert.id() + "/" + doc, admin, "{\"status\":\"verified\"}").ok();
		}
		String online = "{\"online\":true}";
		assertThat(put("/experts/me/availability", expert, online).body()).contains("KYC_REQUIRED");
		set("worker.police-required-for-all", "false");
		put("/experts/me/availability", expert, online).ok();
		set("worker.strict-onboarding", "true");
		assertThat(put("/experts/me/availability", expert, online).body()).contains("KYC_REQUIRED");
		removeOverrides();

		jdbc.update("update kyc_documents set reviewed_at = now() - interval '100 days' where expert_id = ?",
				expert.id());
		String view = "/admin/experts/" + expert.id() + "/onboarding";
		assertThat(get(view, admin).ok().<List<String>>at("$.data.missing")).doesNotContain("DOCUMENT_AADHAAR");
		set("worker.document-valid-days", "90");
		assertThat(get(view, admin).ok().<List<String>>at("$.data.missing")).contains("DOCUMENT_AADHAAR");
	}

	@Test
	void sensitiveServicesNeedTheConfiguredReferences() {
		quietDispatch();
		Login admin = admin();
		Login expert = onlineExpert(admin);
		String view = "/admin/experts/" + expert.id() + "/onboarding";
		for (String phone : List.of("9833333333", "9844444444")) {
			post("/experts/me/onboarding/references", expert,
					"{\"name\":\"Ref\",\"phone\":\"" + phone + "\",\"relation\":\"Neighbour\"}").ok();
		}
		List<String> refs = get(view, admin).at("$.data.references[*].id");
		refs.forEach(r -> put("/admin/experts/" + expert.id() + "/references/" + r + "/verify", admin, "{}").ok());
		put(view, admin, "{\"trainingPassed\":true}").ok();
		assertThat((Boolean) get(view, admin).at("$.data.clearedForSensitiveServices")).isTrue();
		set("worker.min-references", "3");
		assertThat((Boolean) get(view, admin).at("$.data.clearedForSensitiveServices")).isFalse();

		// A service added to the list is then withheld from experts who are not cleared.
		String booking = paidBooking(customerWithMoney(), null);
		set("worker.high-risk-services", "Baby care,Elder care,Cleaning");
		assertThat(offer(expert)).isNull();
		removeOverrides();
		assertThat(offer(expert)).isEqualTo(booking);
	}

	@Test
	void coinsNeededDecideAnExpertsLevel() {
		Login expert = onlineExpert(admin());
		jdbc.update("insert into coin_entries (expert_id, source, coins, earned_on) "
				+ "values (?, 'earlyStart', 20, current_date - 1)", expert.id());
		assertThat((String) get("/experts/me", expert).ok().at("$.data.level")).isEqualTo("Bloom");
		set("worker.level-coins-needed", Target.level(ExpertLevel.BLOOM), "40");
		assertThat((String) get("/experts/me", expert).ok().at("$.data.level")).isEqualTo("Seed");
	}

	// ---------------------------------------------------------------- watching, reminders, messages

	@Test
	void lateArrivalAndLowRatingThresholdsChangeTheDashboard() {
		quietDispatch();
		Login admin = admin();
		Login expert = onlineExpert(admin);
		Login customer = customerWithMoney();
		String rated = completedVisit(customer, expert);
		jdbc.update("insert into booking_ratings (booking_id, stars) values (?::uuid, 3)", rated);
		String late = paidBooking(customer, expert);
		accept(expert, late);
		jdbc.update("update bookings set assigned_at = now() - interval '10 minutes', "
				+ "start_at = now() - interval '10 minutes' where id = ?::uuid", late);

		Reply shipped = get("/admin/dashboard", admin).ok();
		set("allocation.arrival-target-minutes", "5");
		set("safety.rating-review-threshold-tenths", "20");
		Reply changedView = get("/admin/dashboard", admin).ok();
		assertThat(changedView.number("$.data.now.lateArrivals"))
				.isGreaterThan(shipped.number("$.data.now.lateArrivals"));
		assertThat(changedView.number("$.data.now.workersBelowRating"))
				.isLessThan(shipped.number("$.data.now.workersBelowRating"));
	}

	@Test
	void reminderAndOverdueTimesDecideWhenPeopleAreTold() {
		quietDispatch();
		Login expert = onlineExpert(admin());
		Login customer = customerWithMoney();
		String soon = scheduledAndPaid(customer);
		jdbc.update("update bookings set start_at = now() + interval '3 hours' where id = ?::uuid", soon);
		maintenance.run();
		assertThat(messages(soon, "VISIT_REMINDER")).isZero();
		set("notifications.reminder-before-minutes", "240");
		maintenance.run();
		assertThat(messages(soon, "VISIT_REMINDER")).isEqualTo(1);

		String running = paidBooking(customer, expert);
		accept(expert, running);
		start(customer, expert, running);
		jdbc.update("update bookings set started_at = now() - interval '80 minutes' where id = ?::uuid", running);
		maintenance.run();
		assertThat(messages(running, "VISIT_OVERDUE")).as("20 minutes over is within the shipped 30").isZero();
		set("safety.overdue-after-minutes", "10");
		maintenance.run();
		assertThat(messages(running, "VISIT_OVERDUE")).isEqualTo(2);
	}

	@Test
	void everyMessageTemplateIsTheTextThatIsSent() {
		Login customer = customer();
		int checked = 0;
		for (String key : NotificationTemplates.defaults().keySet()) {
			String[] parts = key.substring("notifications.template.".length()).split("[.]");
			String type = parts[0].toUpperCase().replace('-', '_');
			String language = Character.toUpperCase(parts[1].charAt(0)) + parts[1].substring(1);
			put("/notifications/preferences", customer,
					"{\"language\":\"" + language + "\",\"marketing\":false}").ok();
			set(key, "Changed " + key);
			UUID about = UUID.randomUUID();
			notifications.event(customer.id(), type, "Cleaning", null, about.toString());
			assertThat(jdbc.queryForObject("select body from notifications where user_id = ? and type = ? "
					+ "order by created_at desc limit 1", String.class, customer.id(), type)).isEqualTo("Changed " + key);
			checked++;
		}
		assertThat(checked).isEqualTo(39);
	}

	// ---------------------------------------------------------------- helpers

	private void set(String key, String value) {
		set(key, Target.GLOBAL, value);
	}

	private void set(String key, Target target, String value) {
		apply(key, target, value);
		changed.add(new Change(key, target));
	}

	private void apply(String key, Target target, String value) {
		if (maker == null) {
			maker = newAdmin();
			checker = newAdmin();
		}
		UUID id = config.draft(maker, key, target, value, null, "behaviour test");
		config.submit(maker, id);
		config.approve(checker, id, null, true);
	}

	private UUID newAdmin() {
		return jdbc.queryForObject("insert into users (id, phone_e164, full_name, role) values (gen_random_uuid(), ?, "
				+ "'Config admin', 'ADMIN') returning id", UUID.class, "+91" + randomPhone());
	}

	private Login customerWithMoney() {
		Login customer = customer();
		topUp(customer, 5000);
		return customer;
	}

	private String paidBooking(Login customer, Login preferred) {
		String booking = instantBooking(customer, preferred);
		payByWallet(customer, booking).ok();
		return booking;
	}

	/** 11 in the morning, some days ahead: outside the peak windows. */
	private Instant slot(int daysAhead) {
		LocalDate day = schedule.today().plusDays(daysAhead);
		return day.atTime(11, 0).atZone(schedule.zone()).toInstant().truncatedTo(ChronoUnit.SECONDS);
	}

	private String scheduledBody() {
		return "{\"kind\":\"SCHEDULED\",\"serviceTitle\":\"Cleaning\",\"minutes\":60,\"startAt\":\"" + slot(2) + "\"}";
	}

	private String scheduledAndPaid(Login customer) {
		String booking = money("/bookings", customer, scheduledBody()).ok().at("$.data.id");
		payByWallet(customer, booking).ok();
		return booking;
	}

	private void accept(Login expert, String booking) {
		assertThat(offer(expert)).isEqualTo(booking);
		String offerId = get("/experts/me/offers/current", expert).at("$.data.offerId");
		post("/experts/me/offers/" + offerId + "/accept", expert, null).ok();
	}

	/** The booking this expert is being offered now, or null. */
	private String offer(Login expert) {
		Reply reply = get("/experts/me/offers/current", expert).ok();
		return reply.body().contains("offerId") ? reply.at("$.data.job.id") : null;
	}

	private void forgetOffers(String booking) {
		jdbc.update("delete from job_offers where booking_id = ?::uuid", booking);
	}

	private void place(Login expert, double latitude, int secondsAgo) {
		jdbc.update("update experts set latitude = ?, longitude = 77.0, location_at = ? where user_id = ?", latitude,
				java.sql.Timestamp.from(Instant.now().minus(Duration.ofSeconds(secondsAgo))), expert.id());
	}

	private void start(Login customer, Login expert, String booking) {
		String code = get("/bookings/" + booking, customer).at("$.data.checkInOtp");
		if (!"ARRIVED".equals(status(booking))) {
			post("/experts/me/jobs/" + booking + "/arrive", expert, null).ok();
		}
		upload("/experts/me/jobs/" + booking + "/photos/before", expert, PNG).ok();
		post("/experts/me/jobs/" + booking + "/start", expert, "{\"code\":\"" + code + "\"}").ok();
	}

	private Reply finish(Login expert, String booking, String body) {
		put("/experts/me/jobs/" + booking + "/tasks", expert, "{\"doneTasks\":[\"mopping\",\"dusting\",\"surfaces\"]}")
				.ok();
		upload("/experts/me/jobs/" + booking + "/photos/after", expert, PNG).ok();
		return post("/experts/me/jobs/" + booking + "/complete", expert, body);
	}

	private String completedVisit(Login customer, Login expert) {
		String booking = paidBooking(customer, expert);
		accept(expert, booking);
		start(customer, expert, booking);
		finish(expert, booking, null).ok();
		return booking;
	}

	private Reply complaint(Login customer, String booking) {
		return post("/safety/bookings/" + booking + "/complaints", customer,
				"{\"category\":\"SERVICE\",\"description\":\"The floor was not mopped\"}");
	}

	private void waited(String booking, String column, int minutes) {
		jdbc.update("update bookings set " + column + " = now() - make_interval(mins => ?), "
				+ "start_at = least(start_at, now() - make_interval(mins => ?)) where id = ?::uuid", minutes, minutes,
				booking);
	}

	private long cancelFee(Login customer, String booking) {
		post("/bookings/" + booking + "/cancel", customer, null).ok();
		return jdbc.queryForObject("select cancel_fee_paise from bookings where id = ?::uuid", Long.class, booking);
	}

	private long total(String booking) {
		return jdbc.queryForObject("select total_paise from bookings where id = ?::uuid", Long.class, booking);
	}

	private long discount(String booking) {
		return jdbc.queryForObject("select discount_paise from bookings where id = ?::uuid", Long.class, booking);
	}

	private String status(String booking) {
		return jdbc.queryForObject("select status from bookings where id = ?::uuid", String.class, booking);
	}

	private double earnings(Login expert, String path) {
		return get("/experts/me/earnings", expert).ok().number(path);
	}

	private int messages(String booking, String type) {
		return jdbc.queryForObject("select count(*) from notifications where booking_id = ?::uuid and type = ?",
				Integer.class, booking, type);
	}
}
