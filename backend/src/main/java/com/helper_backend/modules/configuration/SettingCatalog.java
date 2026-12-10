package com.helper_backend.modules.configuration;

import static com.helper_backend.modules.configuration.Setting.ScopeType.CATEGORY;
import static com.helper_backend.modules.configuration.Setting.ScopeType.CITY;
import static com.helper_backend.modules.configuration.Setting.ScopeType.LEVEL;
import static com.helper_backend.modules.configuration.Setting.ScopeType.SERVICE;
import static com.helper_backend.modules.configuration.Setting.ScopeType.WORKER;
import static com.helper_backend.modules.configuration.Setting.ScopeType.ZONE;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.helper_backend.config.PlatformProperties;
import com.helper_backend.config.RulesProperties;
import com.helper_backend.config.VisitProperties;
import com.helper_backend.modules.helper.domain.ExpertLevel;
import com.helper_backend.modules.notification.NotificationTemplates;

/**
 * Every business setting, in one place. The shipped value of each one is what the backend did before
 * configuration existed (it still honours the old application properties). Secrets, sign-in security,
 * the minimum age and the ledger rules are deliberately not here.
 */
@Component
public class SettingCatalog {

	public enum PriceModel {
		OPTION_TABLE, HOURLY
	}

	public enum TaxMode {
		EXCLUSIVE, INCLUSIVE
	}

	public enum PayModel {
		LEVEL_RATE, PLATFORM_PERCENT, PLATFORM_FIXED, WORKER_HOURLY
	}

	public enum DiscountFunding {
		SHARED, PLATFORM
	}

	public enum TravelReference {
		NONE, ZONE_CENTRE
	}

	/** Distance up to which a travel charge applies. */
	public record Slab(int upToKm, int paise) {
	}

	public record Window(int fromMinute, int toMinute) {
	}

	/** Percentages for expert ranking; always 100 in total. */
	public record Weights(int eta, int distance, int rating, int experience, int fairness) {
	}

	/** Services that always need extra clearance. Configuration may add to this list, never remove. */
	public static final List<String> ALWAYS_HIGH_RISK = List.of("Baby care", "Elder care");

	private static final Setting.ScopeType[] PRICE = { CITY, ZONE, CATEGORY, SERVICE };
	private static final Setting.ScopeType[] PLACE = { CITY, ZONE };
	private static final Setting.ScopeType[] PAY = { CITY, ZONE, CATEGORY, SERVICE, LEVEL, WORKER };
	private static final int MAX_PAISE = 10_000_000;

	private final Map<String, Setting<?>> all = new LinkedHashMap<>();

	// ---- pricing and offers
	public final Setting<PriceModel> priceModel;
	public final Setting<Integer> hourlyPaise;
	public final Setting<Map<Integer, Integer>> instantOptionPrices;
	public final Setting<Map<Integer, Integer>> scheduleOptionPrices;
	public final Setting<Map<Integer, Integer>> extendOptionPrices;
	public final Setting<Integer> platformFeePaise;
	public final Setting<TaxMode> taxMode;
	public final Setting<Integer> serviceTaxBp;
	public final Setting<Integer> feeTaxBp;
	public final Setting<Integer> minimumChargePaise;
	public final Setting<Integer> peakSurchargePaise;
	public final Setting<List<Window>> peakWindows;
	public final Setting<Integer> weekendSurchargePaise;
	public final Setting<List<LocalDate>> festivalDates;
	public final Setting<Integer> festivalSurchargePaise;
	public final Setting<Integer> surgeBp;
	public final Setting<List<Slab>> travelSlabs;
	public final Setting<TravelReference> travelReference;
	public final Setting<Integer> travelWorkerShareBp;
	public final Setting<Integer> gatewayExpenseBp;
	public final Setting<Integer> couponFloorPaise;
	public final Setting<DiscountFunding> discountFunding;
	public final Setting<String> firstBookingCoupon;

	// ---- worker pay and levels
	public final Setting<PayModel> payModel;
	public final Setting<Integer> commissionBp;
	public final Setting<Integer> platformFixedPaise;
	public final Setting<Integer> workerHourlyPaise;
	public final Setting<Integer> levelWeekdayHourlyPaise;
	public final Setting<Integer> levelWeekendHourlyPaise;
	public final Setting<Integer> levelCoinsNeeded;

	// ---- booking
	public final Setting<Boolean> instantEnabled;
	public final Setting<Boolean> scheduledEnabled;
	public final Setting<Boolean> serviceAvailable;
	public final Setting<Boolean> newBookingsEnabled;
	public final Setting<Integer> minMinutes;
	public final Setting<Integer> maxMinutes;
	public final Setting<Integer> slotIntervalMinutes;
	public final Setting<Integer> firstSlotMinute;
	public final Setting<Integer> lastSlotMinute;
	public final Setting<Integer> bookableDays;
	public final Setting<Integer> sameDayLeadMinutes;
	public final Setting<Boolean> enforceOperatingHours;
	public final Setting<Integer> opensAtHour;
	public final Setting<Integer> closesAtHour;
	public final Setting<Integer> maxExtraMinutes;
	public final Setting<Integer> rescheduleLimit;
	public final Setting<Integer> paymentWindowMinutes;
	public final Setting<Integer> unassignedTimeoutMinutes;

	// ---- allocation
	public final Setting<Integer> initialRadiusKm;
	public final Setting<Integer> expandedRadiusKm;
	public final Setting<Integer> expandAfterSeconds;
	public final Setting<Integer> preferredHeadStartSeconds;
	public final Setting<Integer> offerTtlSeconds;
	public final Setting<Integer> allocationTimeoutSeconds;
	public final Setting<Integer> dispatchLeadMinutes;
	public final Setting<Integer> defaultEtaMinutes;
	public final Setting<Integer> locationFreshSeconds;
	public final Setting<Integer> maxDailyMinutes;
	public final Setting<Weights> weights;

	// ---- cancellation and refunds
	public final Setting<RulesProperties.CancellationPolicy> cancellationPolicy;
	public final Setting<Integer> cancellationFeePaise;
	public final Setting<Integer> freeCancellationMinutes;
	public final Setting<Integer> arrivedFeeBp;
	public final Setting<Integer> approvedBeforeAssignmentFeePaise;
	public final Setting<Integer> approvedAfterAcceptanceFeePaise;
	public final Setting<Integer> approvedFreeCancellationMinutes;
	public final Setting<Integer> approvedArrivedFeeBp;
	public final Setting<Integer> customerNoShowWaitMinutes;
	public final Setting<Integer> customerNoShowBp;
	public final Setting<Integer> workerNoShowWaitMinutes;
	public final Setting<Integer> complaintWindowHours;

	// ---- tips, wallet, payouts
	public final Setting<Integer> tipMinPaise;
	public final Setting<Integer> tipMaxPaise;
	public final Setting<Integer> tipWindowDays;
	public final Setting<Boolean> walletTopUpEnabled;
	public final Setting<Integer> topUpBonusThresholdPaise;
	public final Setting<Integer> topUpBonusPercent;
	public final Setting<Integer> earlyPayoutPercent;
	public final Setting<Integer> earlyPayoutStepPaise;
	public final Setting<Integer> tdsWithPanBp;
	public final Setting<Integer> tdsWithoutPanBp;
	public final Setting<Integer> payoutHoldHours;

	// ---- worker requirements, safety, notifications, application
	public final Setting<Boolean> policeRequiredForAll;
	public final Setting<Integer> minReferences;
	public final Setting<Integer> documentValidDays;
	public final Setting<Boolean> strictOnboarding;
	public final Setting<List<String>> highRiskServices;
	public final Setting<Boolean> completionCodeRequired;
	public final Setting<Boolean> extensionApprovalRequired;
	public final Setting<Integer> sosAcknowledgeMinutes;
	public final Setting<Integer> overdueAfterMinutes;
	public final Setting<Integer> reminderBeforeMinutes;
	public final Setting<Boolean> requireCoordinates;
	public final Setting<Boolean> registrationEnabled;
	public final Setting<Integer> arrivalTargetMinutes;
	public final Setting<Integer> cancellationFeeWorkerShareBp;
	public final Setting<Integer> payoutMinimumPaise;
	public final Setting<Integer> refundApprovalLimitPaise;
	public final Setting<Integer> payoutReviewPaise;
	public final Setting<Integer> ratingReviewTenths;
	public final Setting<Integer> escalationHours;
	public final Setting<Integer> documentExpiryReminderDays;
	public final Setting<String> emergencyContact;
	public final Setting<String> minCustomerVersion;
	public final Setting<String> minWorkerVersion;
	public final Setting<Boolean> updateMandatory;
	public final Setting<String> termsVersion;
	public final Setting<String> privacyVersion;
	public final Setting<String> featureFlags;
	public final Setting<Boolean> maintenanceMode;
	public final Setting<Integer> checkInIntervalMinutes;

	public SettingCatalog(PlatformProperties platform, RulesProperties rules, VisitProperties visit) {
		PlatformProperties.Booking b = platform.booking();

		priceModel = choice("pricing.model", PriceModel.class, PriceModel.OPTION_TABLE).scoped(PRICE).sensitive()
				.appImpact("The apps list the prices of the option table");
		hourlyPaise = number("pricing.hourly-paise", 0, 0, MAX_PAISE).scoped(PRICE).sensitive();
		instantOptionPrices = optionPrices("pricing.instant-option-prices");
		scheduleOptionPrices = optionPrices("pricing.schedule-option-prices");
		extendOptionPrices = optionPrices("pricing.extend-option-prices");
		platformFeePaise = number("pricing.platform-fee-paise", b.platformFeePaise(), 0, MAX_PAISE).scoped(PRICE)
				.sensitive();
		taxMode = choice("pricing.tax-mode", TaxMode.class, TaxMode.EXCLUSIVE).sensitive()
				.appImpact("The customer app adds tax and fee on top of the price");
		serviceTaxBp = number("pricing.service-tax-bp", b.serviceTaxBasisPoints(), 0, 2800).sensitive();
		feeTaxBp = number("pricing.fee-tax-bp", b.feeTaxBasisPoints(), 0, 2800).sensitive();
		minimumChargePaise = number("pricing.minimum-charge-paise", 0, 0, MAX_PAISE).scoped(PRICE).sensitive();
		peakSurchargePaise = number("pricing.peak-surcharge-paise", b.peakSurchargePaise(), 0, MAX_PAISE)
				.scoped(PRICE).sensitive();
		peakWindows = define("pricing.peak-windows", SettingCatalog::windows,
				List.of(new Window(420, 540), new Window(1080, 1200)))
				.rule("list", "from-to minutes of the day, comma separated, not overlapping, for example 420-540")
				.scoped(PLACE).sensitive();
		weekendSurchargePaise = number("pricing.weekend-surcharge-paise", 0, 0, MAX_PAISE).scoped(PRICE).sensitive();
		festivalDates = define("pricing.festival-dates", raw -> list(raw).stream().map(LocalDate::parse).toList(),
				List.<LocalDate>of()).rule("list", "dates as yyyy-mm-dd, comma separated").scoped(PLACE).sensitive();
		festivalSurchargePaise = number("pricing.festival-surcharge-paise", 0, 0, MAX_PAISE).scoped(PRICE).sensitive();
		surgeBp = number("pricing.surge-bp", 0, 0, 10_000).scoped(PRICE).sensitive();
		travelSlabs = define("pricing.travel-slabs", SettingCatalog::slabs, List.<Slab>of())
				.rule("list", "km:paise pairs, distances increasing, for example 2:0,5:2000").scoped(PLACE).sensitive()
				.appImpact("The customer app bill has no travel line");
		travelReference = choice("pricing.travel-reference", TravelReference.class, TravelReference.NONE)
				.scoped(PLACE).sensitive().partial("Only the zone centre can be the reference point");
		travelWorkerShareBp = number("pricing.travel-worker-share-bp", -1, -1, 10_000).scoped(PLACE).sensitive();
		gatewayExpenseBp = number("pricing.gateway-expense-bp", 0, 0, 1000).sensitive()
				.partial("An estimate for previews and reports; no gateway is connected");
		couponFloorPaise = number("offers.coupon-floor-paise", 100, 100, MAX_PAISE).sensitive();
		discountFunding = choice("offers.discount-funding", DiscountFunding.class, DiscountFunding.SHARED).sensitive();
		firstBookingCoupon = define("offers.first-booking-coupon", raw -> matching(raw, "|[A-Z0-9]{3,20}"), "")
				.rule("text", "empty, or an existing coupon code of 3 to 20 capitals and digits")
				.sensitive().appImpact("The bill would show a discount the customer did not type");

		payModel = choice("pay.model", PayModel.class,
				rules.earningsModel() == RulesProperties.EarningsModel.COMMISSION ? PayModel.PLATFORM_PERCENT
						: PayModel.LEVEL_RATE).scoped(PRICE).sensitive().appImpact("The worker app shows a rate card");
		commissionBp = number("pay.platform-commission-bp", rules.commissionBasisPoints(), 0, 10_000).scoped(PAY)
				.sensitive();
		platformFixedPaise = number("pay.platform-fixed-paise", 0, 0, MAX_PAISE).scoped(PAY).sensitive();
		workerHourlyPaise = number("pay.worker-hourly-paise", 0, 0, MAX_PAISE).scoped(PAY).sensitive();
		levelWeekdayHourlyPaise = number("pay.level-weekday-hourly-paise",
				c -> level(c).weekdayHourly * 100, 0, MAX_PAISE).scoped(CITY, ZONE, LEVEL, WORKER).sensitive();
		levelWeekendHourlyPaise = number("pay.level-weekend-hourly-paise",
				c -> level(c).weekendHourly * 100, 0, MAX_PAISE).scoped(CITY, ZONE, LEVEL, WORKER).sensitive();
		levelCoinsNeeded = number("worker.level-coins-needed", c -> level(c).coinsNeeded, 0, 100_000).scoped(LEVEL)
				.sensitive();

		instantEnabled = flag("booking.instant-enabled", true).scoped(PRICE);
		scheduledEnabled = flag("booking.scheduled-enabled", true).scoped(PRICE);
		serviceAvailable = flag("booking.service-available", true).scoped(PRICE);
		newBookingsEnabled = flag("app.new-bookings-enabled", true).scoped(PLACE).sensitive();
		minMinutes = number("booking.min-minutes", 30, 15, 480).scoped(PRICE).sensitive();
		maxMinutes = number("booking.max-minutes", 480, 15, 720).scoped(PRICE).sensitive();
		slotIntervalMinutes = number("booking.slot-interval-minutes", 30, 15, 120)
				.appImpact("The schedule screen draws half-hour slots");
		firstSlotMinute = number("booking.first-slot-minute", 420, 0, 1439).scoped(PLACE);
		lastSlotMinute = number("booking.last-slot-minute", 1230, 0, 1439).scoped(PLACE);
		bookableDays = number("booking.bookable-days", b.bookableDays(), 1, 60);
		sameDayLeadMinutes = number("booking.same-day-lead-minutes", (int) b.sameDayLead().toMinutes(), 0, 1440)
				.scoped(PLACE);
		enforceOperatingHours = flag("booking.enforce-operating-hours", rules.enforceOperatingHours()).scoped(PLACE);
		opensAtHour = number("booking.opens-at-hour", rules.opensAtHour(), 0, 23).scoped(PLACE);
		closesAtHour = number("booking.closes-at-hour", rules.closesAtHour(), 1, 24).scoped(PLACE);
		maxExtraMinutes = number("booking.max-extra-minutes", 240, 0, 480).scoped(PRICE);
		rescheduleLimit = number("booking.reschedule-limit", 1, 0, 5).scoped(PRICE).sensitive();
		paymentWindowMinutes = number("booking.payment-window-minutes", (int) b.paymentWindow().toMinutes(), 5, 120);
		unassignedTimeoutMinutes = number("booking.unassigned-timeout-minutes",
				(int) b.unassignedTimeout().toMinutes(), 10, 1440);

		initialRadiusKm = number("allocation.initial-radius-km", 3, 1, 50);
		expandedRadiusKm = number("allocation.expanded-radius-km", 5, 1, 50);
		expandAfterSeconds = number("allocation.expand-after-seconds", 60, 0, 3600);
		preferredHeadStartSeconds = number("allocation.preferred-head-start-seconds", 120, 0, 3600);
		offerTtlSeconds = number("allocation.offer-ttl-seconds", (int) b.offerTtl().toSeconds(), 15, 600);
		allocationTimeoutSeconds = number("allocation.timeout-seconds", (int) rules.allocationTimeout().toSeconds(),
				60, 3600);
		dispatchLeadMinutes = number("allocation.dispatch-lead-minutes", (int) b.dispatchLead().toMinutes(), 0, 1440);
		defaultEtaMinutes = number("allocation.default-eta-minutes", b.defaultEtaMinutes(), 1, 240);
		locationFreshSeconds = number("allocation.location-fresh-seconds", 60, 10, 3600);
		maxDailyMinutes = number("allocation.max-daily-minutes", 0, 0, 1440);
		weights = define("allocation.weights", SettingCatalog::weightsOf, new Weights(40, 25, 15, 10, 10))
				.rule("list", "five percentages totalling 100: eta,distance,rating,experience,fairness");
		number("allocation.travel-buffer-minutes", 0, 0, 240).storedOnly();
		arrivalTargetMinutes = number("allocation.arrival-target-minutes", 30, 5, 240)
				.partial("Late arrivals are counted on the dashboard; nothing happens automatically");

		cancellationPolicy = choice("cancellation.policy", RulesProperties.CancellationPolicy.class,
				rules.cancellationPolicy()).scoped(PRICE).sensitive().appImpact("The apps print the cancellation text");
		cancellationFeePaise = number("cancellation.fee-paise", b.cancellationFeePaise(), 0, MAX_PAISE).scoped(PRICE)
				.sensitive().appImpact("The apps print the fee");
		freeCancellationMinutes = number("cancellation.free-before-minutes",
				(int) b.freeCancellationBefore().toMinutes(), 0, 10_080).scoped(PRICE).sensitive()
				.appImpact("The apps print the cut-off");
		arrivedFeeBp = number("cancellation.arrived-fee-bp", 10_000, 0, 10_000).scoped(PRICE).sensitive()
				.appImpact("The apps say the full charge applies after arrival");
		approvedBeforeAssignmentFeePaise = number("cancellation.approved-before-assignment-fee-paise",
				orUndecided(rules.beforeAssignmentFeePaise()), -1, MAX_PAISE).scoped(PRICE).sensitive();
		approvedAfterAcceptanceFeePaise = number("cancellation.approved-after-acceptance-fee-paise",
				orUndecided(rules.afterAcceptanceFeePaise()), -1, MAX_PAISE).scoped(PRICE).sensitive();
		approvedFreeCancellationMinutes = number("cancellation.approved-free-before-minutes",
				(int) rules.scheduledFreeCancellationBefore().toMinutes(), 0, 10_080).scoped(PRICE).sensitive();
		approvedArrivedFeeBp = number("cancellation.approved-arrived-fee-bp", 5000, 0, 10_000).scoped(PRICE)
				.sensitive();
		customerNoShowWaitMinutes = number("cancellation.customer-no-show-wait-minutes",
				(int) visit.customerNoShowAfter().toMinutes(), 5, 120).scoped(PRICE).sensitive();
		customerNoShowBp = number("cancellation.customer-no-show-charge-bp", visit.customerNoShowPercent() * 100, 0,
				10_000).scoped(PRICE).sensitive();
		workerNoShowWaitMinutes = number("cancellation.worker-no-show-wait-minutes",
				(int) visit.workerNoShowAfter().toMinutes(), 5, 120).scoped(PRICE).sensitive();
		// Never shorter than a day: customers must keep time to complain.
		complaintWindowHours = number("cancellation.complaint-window-hours", (int) rules.complaintWindow().toHours(),
				24, 720).scoped(PRICE).sensitive();
		cancellationFeeWorkerShareBp = number("cancellation.fee-worker-share-bp", 0, 0, 10_000).scoped(PRICE).sensitive();

		tipMinPaise = number("tips.min-paise", visit.tipMinPaise(), 100, MAX_PAISE).sensitive();
		tipMaxPaise = number("tips.max-paise", visit.tipMaxPaise(), 100, MAX_PAISE).sensitive();
		tipWindowDays = number("tips.window-days", (int) visit.tipWindow().toDays(), 1, 30);

		// Only new top-ups can be switched off. Money already in a wallet can always be spent.
		walletTopUpEnabled = flag("payments.wallet-top-up-enabled", true).sensitive()
				.appImpact("The customer app offers adding money");
		topUpBonusThresholdPaise = number("payments.top-up-bonus-threshold-paise", 50_000, 0, MAX_PAISE).sensitive()
				.appImpact("The wallet screen advertises the bonus");
		topUpBonusPercent = number("payments.top-up-bonus-percent", 5, 0, 20).sensitive()
				.appImpact("The wallet screen advertises the bonus");
		earlyPayoutPercent = number("payout.early-percent", 60, 0, 100).sensitive();
		earlyPayoutStepPaise = number("payout.early-step-paise", 5000, 100, MAX_PAISE).sensitive();
		tdsWithPanBp = number("payout.tds-with-pan-bp", 100, 0, 3000).sensitive();
		tdsWithoutPanBp = number("payout.tds-without-pan-bp", 2000, 0, 3000).sensitive();
		payoutHoldHours = number("payout.destination-hold-hours", (int) rules.payoutDestinationHold().toHours(),
				(int) Math.min(24, rules.payoutDestinationHold().toHours()), 720).sensitive();
		define("payout.frequency", raw -> matching(raw, "DAILY|WEEKLY|FORTNIGHTLY|MONTHLY"), "WEEKLY")
				.rule("choice", "DAILY, WEEKLY, FORTNIGHTLY, MONTHLY").storedOnly()
				.sensitive();
		payoutMinimumPaise = number("payout.minimum-paise", 0, 0, MAX_PAISE).sensitive();
		refundApprovalLimitPaise = number("payout.refund-approval-limit-paise", 0, 0, MAX_PAISE).sensitive();
		payoutReviewPaise = number("payout.suspicious-review-threshold-paise", 0, 0, MAX_PAISE).sensitive();

		policeRequiredForAll = flag("worker.police-required-for-all", true).sensitive()
				.appImpact("The worker app demands a police certificate from everyone");
		minReferences = number("worker.min-references", visit.minReferences(), Math.min(2, visit.minReferences()), 10)
				.sensitive();
		documentValidDays = number("worker.document-valid-days", 365, 90, 730).sensitive();
		// A deployment that already enforces the extra checks cannot be loosened from configuration.
		strictOnboarding = define("worker.strict-onboarding",
				raw -> Boolean.parseBoolean(matching(raw, visit.strictOnboarding() ? "true" : "true|false")),
				visit.strictOnboarding()).rule("boolean", "true or false; cannot loosen the deployment").sensitive()
				.appImpact("The worker app has no screens for the extra checks");
		highRiskServices = define("worker.high-risk-services", SettingCatalog::highRisk, ALWAYS_HIGH_RISK)
				.rule("list", "service titles; must keep Baby care and Elder care").sensitive();
		number("worker.referral-reward-paise", 0, 0, MAX_PAISE).storedOnly().sensitive();
		number("worker.incentive-paise", 0, 0, MAX_PAISE).storedOnly().sensitive();
		number("offers.customer-referral-reward-paise", 0, 0, MAX_PAISE).storedOnly().sensitive();

		completionCodeRequired = flag("visit.completion-code-required", false).sensitive()
				.appImpact("The worker app must ask the customer for the completion code");
		extensionApprovalRequired = flag("visit.extension-approval-required", false).sensitive()
				.appImpact("Apps older than Step 8 cannot ask for or answer an approval");
		sosAcknowledgeMinutes = number("safety.sos-acknowledge-minutes", 5, 1, 120).sensitive()
				.partial("An alert not acknowledged in this time is marked overdue on the dashboard; no message is sent");
		overdueAfterMinutes = number("safety.overdue-after-minutes", (int) visit.overdueAfter().toMinutes(), 5, 120)
				.sensitive().partial("Alerts are recorded; message delivery is simulated");
		checkInIntervalMinutes = number("safety.check-in-interval-minutes", 60, 15, 240).sensitive()
				.partial("The Worker App asks only when the feature flag safety-check-prompts=on; nothing is sent while the app is closed");
		emergencyContact = text("safety.emergency-contact", 80).sensitive()
				.partial("Both apps show it on the emergency contacts screen; nothing dials it automatically");
		ratingReviewTenths = number("safety.rating-review-threshold-tenths", 35, 10, 50)
				.partial("Experts below it are counted on the dashboard; nothing happens automatically");
		escalationHours = number("safety.escalation-hours", 24, 1, 240)
				.partial("Older open cases are counted on the dashboard; nothing happens automatically");

		reminderBeforeMinutes = number("notifications.reminder-before-minutes",
				(int) visit.reminderBefore().toMinutes(), 5, 1440);
		NotificationTemplates.defaults().forEach((key, value) -> define(key, raw -> bounded(raw, 300), value)
				.rule("text", "1 to 300 characters").partial("Message delivery is simulated until a provider is connected"));
		documentExpiryReminderDays = number("notifications.document-expiry-reminder-days", 30, 1, 90)
				.partial("Documents expiring in this time are counted on the dashboard; no reminder is sent; nothing happens automatically");

		requireCoordinates = flag("zones.require-coordinates", true).sensitive()
				.appImpact("Off lets an address without a location skip the service area, local prices and travel charges");
		maintenanceMode = flag("app.maintenance-mode", false).sensitive()
				.appImpact("Both apps show a maintenance screen; live visits and SOS keep working");
		registrationEnabled = flag("app.registration-enabled", true).sensitive();
		minCustomerVersion = text("app.min-customer-version", 20).partial("Both apps block themselves below this version when the update is mandatory; the backend does not refuse old versions");
		minWorkerVersion = text("app.min-worker-version", 20).partial("Both apps block themselves below this version when the update is mandatory; the backend does not refuse old versions");
		updateMandatory = flag("app.update-mandatory", false).partial("Both apps block themselves below this version when the update is mandatory; the backend does not refuse old versions");
		termsVersion = text("app.terms-version", 20).sensitive().partial("Both apps ask for acceptance of a new version; the legal text itself is not served");
		privacyVersion = text("app.privacy-version", 20).sensitive().partial("Both apps ask for acceptance of a new version; the legal text itself is not served");
		featureFlags = text("app.feature-flags", 500).partial(
				"name=on or name=off, comma separated. Known names: chat, visit-sharing (on unless off), safety-check-prompts (off unless on)");
	}

	public Collection<Setting<?>> all() {
		return all.values();
	}

	public Setting<?> require(String key) {
		Setting<?> found = all.get(key);
		if (found == null) {
			throw new IllegalArgumentException("Unknown setting: " + key);
		}
		return found;
	}

	/** One switch out of the {@code name=on,name=off} list; anything not listed keeps its default. */
	public boolean featureOn(ConfigSnapshot config, String name, boolean fallback) {
		for (String part : list(config.get(featureFlags))) {
			if (part.equals(name + "=on")) {
				return true;
			}
			if (part.equals(name + "=off")) {
				return false;
			}
		}
		return fallback;
	}

	/** The stored text form of a value, as the parsers read it. */
	public static String asText(Object value) {
		if (value instanceof Window w) {
			return w.fromMinute() + "-" + w.toMinute();
		}
		if (value instanceof Slab s) {
			return s.upToKm() + ":" + s.paise();
		}
		if (value instanceof Weights w) {
			return w.eta() + "," + w.distance() + "," + w.rating() + "," + w.experience() + "," + w.fairness();
		}
		if (value instanceof Collection<?> list) {
			return list.stream().map(SettingCatalog::asText).collect(Collectors.joining(","));
		}
		if (value instanceof Map<?, ?> map) {
			return map.entrySet().stream().map(e -> e.getKey() + ":" + e.getValue()).collect(Collectors.joining(","));
		}
		return String.valueOf(value);
	}

	/** Replaces prices of the option table for the listed durations; empty keeps the table. */
	private Setting<Map<Integer, Integer>> optionPrices(String key) {
		return define(key, SettingCatalog::prices, Map.<Integer, Integer>of())
				.rule("list", "minutes:paise pairs, for example 60:12900,120:23900")
				.scoped(PRICE).sensitive().appImpact("Check that the customer app shows the prices the API returns");
	}

	private static Map<Integer, Integer> prices(String raw) {
		Map<Integer, Integer> out = new LinkedHashMap<>();
		for (String part : list(raw)) {
			String[] pair = part.split(":");
			int minutes = Integer.parseInt(pair[0]);
			int paise = Integer.parseInt(pair[1]);
			if (pair.length != 2 || minutes < 15 || minutes > 720 || paise < 100 || paise > MAX_PAISE
					|| out.put(minutes, paise) != null) {
				throw new IllegalArgumentException("Pairs of minutes:paise, each duration once, at least 100 paise");
			}
		}
		return out;
	}

	// ---------------------------------------------------------------- types

	private <T> Setting<T> define(String key, Function<String, T> parser, T fallback) {
		return add(new Setting<>(key, parser, c -> fallback));
	}

	private <T> Setting<T> add(Setting<T> setting) {
		if (all.put(setting.key(), setting) != null) {
			throw new IllegalStateException("Setting defined twice: " + setting.key());
		}
		return setting;
	}

	private Setting<Integer> number(String key, int fallback, int min, int max) {
		return number(key, c -> fallback, min, max);
	}

	private Setting<Integer> number(String key, Function<ConfigContext, Integer> fallback, int min, int max) {
		return add(new Setting<>(key, raw -> {
			int value = Integer.parseInt(raw.trim());
			if (value < min || value > max) {
				throw new IllegalArgumentException("Must be between " + min + " and " + max);
			}
			return value;
		}, fallback)).rule("integer", "whole number from " + min + " to " + max);
	}

	private Setting<Boolean> flag(String key, boolean fallback) {
		return define(key, raw -> Boolean.parseBoolean(matching(raw, "true|false")), fallback).rule("boolean", "true or false");
	}

	private <E extends Enum<E>> Setting<E> choice(String key, Class<E> type, E fallback) {
		return define(key, raw -> Enum.valueOf(type, raw.trim()), fallback).rule("choice",
				Arrays.stream(type.getEnumConstants()).map(Enum::name).collect(Collectors.joining(", ")));
	}

	private Setting<String> text(String key, int max) {
		return define(key, raw -> bounded(raw, max), "").rule("text", "1 to " + max + " characters");
	}

	private static String bounded(String raw, int max) {
		if (raw.isBlank() || raw.length() > max) {
			throw new IllegalArgumentException("Between 1 and " + max + " characters");
		}
		return raw;
	}

	private static String matching(String raw, String pattern) {
		if (!raw.matches(pattern)) {
			throw new IllegalArgumentException("Not an accepted value");
		}
		return raw;
	}

	private static List<String> list(String raw) {
		return raw.isBlank() ? List.of() : Arrays.stream(raw.split(",")).map(String::trim).toList();
	}

	private static List<Window> windows(String raw) {
		List<Window> out = new ArrayList<>();
		for (String part : list(raw)) {
			String[] ends = part.split("-");
			Window w = new Window(Integer.parseInt(ends[0]), Integer.parseInt(ends[1]));
			if (ends.length != 2 || w.fromMinute() < 0 || w.toMinute() > 1439 || w.fromMinute() > w.toMinute()
					|| out.stream().anyMatch(o -> w.fromMinute() <= o.toMinute() && o.fromMinute() <= w.toMinute())) {
				throw new IllegalArgumentException("Windows are non-overlapping from-to minutes of the day");
			}
			out.add(w);
		}
		return List.copyOf(out);
	}

	/** "2:0,5:2000" means free up to 2 km, then 20 rupees up to 5 km. Beyond the last, the last applies. */
	private static List<Slab> slabs(String raw) {
		List<Slab> out = new ArrayList<>();
		for (String part : list(raw)) {
			String[] pair = part.split(":");
			Slab s = new Slab(Integer.parseInt(pair[0]), Integer.parseInt(pair[1]));
			Slab last = out.isEmpty() ? new Slab(0, 0) : out.get(out.size() - 1);
			if (pair.length != 2 || s.upToKm() <= last.upToKm() || s.paise() < last.paise() || s.paise() > MAX_PAISE) {
				throw new IllegalArgumentException("Distances must increase and charges must not decrease");
			}
			out.add(s);
		}
		return List.copyOf(out);
	}

	private static Weights weightsOf(String raw) {
		List<Integer> w = list(raw).stream().map(Integer::parseInt).toList();
		if (w.size() != 5 || w.stream().anyMatch(x -> x < 0) || w.stream().mapToInt(Integer::intValue).sum() != 100) {
			throw new IllegalArgumentException("Five percentages (eta,distance,rating,experience,fairness) totalling 100");
		}
		return new Weights(w.get(0), w.get(1), w.get(2), w.get(3), w.get(4));
	}

	private static List<String> highRisk(String raw) {
		List<String> services = list(raw);
		if (!services.containsAll(ALWAYS_HIGH_RISK)) {
			throw new IllegalArgumentException("Must keep " + String.join(" and ", ALWAYS_HIGH_RISK));
		}
		return services;
	}

	private static ExpertLevel level(ConfigContext c) {
		return c.level() == null ? ExpertLevel.SEED : ExpertLevel.valueOf(c.level());
	}

	private static int orUndecided(Integer value) {
		return value == null ? -1 : value;
	}
}
