# Business configuration

Business rules are stored as versioned settings in PostgreSQL (`config_versions`, migration V14). With no
rows in that table, the backend behaves as it did before V14: every setting falls back to its shipped value,
taken from the application properties.

Administrators manage these settings through `/api/v1/admin/config/*` (migration V15 and later); see the
[admin integration guide](admin-integration-guide.md).

## Where the code is

| Part | Location |
|---|---|
| Setting list, limits, scopes, defaults | `modules/configuration/SettingCatalog` |
| Precedence | `modules/configuration/ConfigSnapshot` |
| Draft, approval, rollback, history | `modules/configuration/ConfigurationService` |
| Calculations | `modules/pricing/PricingEngine` (pure), `PricingService` (booking use) |
| Message texts (English, Hindi, Marathi) | `modules/notification/NotificationTemplates` |

Credentials, keys, JWT secrets and provider API keys are not settings and cannot be stored here. OTP length,
OTP cooldown and other authentication rules are not settings either.

## Precedence

A setting can be overridden along three dimensions. Each setting allows only the scopes listed in the table
at the end.

1. Worker: one worker, then worker level.
2. Service: one service, then service category.
3. Location: zone, then city.

When two overrides compete, the worker dimension decides first, then the service dimension, then the
location. A service override therefore beats a zone override. Without an override the global database value
applies, and without that the shipped value.

Values that depend on each other (minimum and maximum duration, opening and closing hour, radius pairs and
so on) are checked across all scope combinations and later scheduled changes before approval.

## Versioning and approval

`DRAFT` → `PENDING_APPROVAL` → `APPROVED` or `REJECTED`. A proposal can also be `WITHDRAWN`. An approved
version reads as `SCHEDULED`, `ACTIVE` or `SUPERSEDED` (view `config_version_states`).

- Only an active administrator can propose or decide.
- Settings marked "Two people" need a second administrator to approve (also a database constraint).
- Settings marked "Apps must be ready" need an explicit confirmation that the apps handle the new value.
- A change is never backdated. A rollback is a new proposal that goes through the same approval.
- Each row keeps the old value, new value, author, approver, reason, effective time and timestamps.
  A database trigger blocks deletes and edits of decided rows.
- Values are read from the database for each operation and are not cached, so all instances see a change.

## What a booking keeps

`bookings.terms_snapshot` stores the price lines, pay model, discount funding, travel share, cancellation,
no-show and complaint rules, and the configuration versions used. A trigger stops later edits of the
snapshot. A later setting change does not alter a confirmed booking. Bookings created before V14 have no
snapshot and use the shipped values.

A worker-specific pay override is read as it was when the booking was created.

## Pricing

Money is integer paise. Percentages are basis points (100 = 1%) and round half up. The server calculates
every amount; no price from an app is trusted.

| Case | Result |
|---|---|
| Service ₹129 + fee ₹10, tax added on top (shipped) | tax ₹8.25, total ₹147.25 |
| The same with tax included in the price | total ₹129.00: service ₹113.33, fee ₹8.47, tax ₹7.20 |
| Worker pay on ₹149, 10% commission | ₹134.10 |
| The same after a ₹10 discount that the platform funds | ₹143.10 |
| Worker pay on ₹149, fixed ₹25 commission | ₹124.00 |
| Level "Seed", 60 minutes | ₹120 weekday, ₹140 weekend |

Full breakdown: service ₹149, fee ₹10, travel ₹20, level-rate pay, half of travel to the worker, 2% gateway
expense.

| Line | Amount |
|---|---|
| Tax | ₹10.25 |
| Customer pays | ₹189.25 |
| Worker receives | ₹130.00 |
| Commission on the service | ₹29.00 |
| Platform gross revenue | ₹49.00 |
| Gateway expense | ₹3.79 |
| Estimated net revenue | ₹45.21 |

The GST rates (5% on service, 18% on fee) are the values the apps already used. They are **not approved** tax
advice and need confirmation.

## Zones and PostGIS

Zones can be a circle or a GeoJSON polygon. With the PostGIS extension installed, the database does the
coverage test and `db/migration/afterMigrate.sql` creates spatial indexes. Without it, the backend does the
same test in Java. The application never installs the extension; after installing it, run the migrations
again (restart) so that the indexes are created.

- Booking, pricing and offering work follow the same circle or outline.
- Verified locally: the Java path only (no PostGIS on the development machine).
- The PostGIS query and indexes run in the CI job with PostGIS, not locally.
- Existing zone circles are `PROVISIONAL`, not approved boundaries.
- Addresses without coordinates are refused for a quote or booking (`zones.require-coordinates` ships on since the
  Step 8 completion). The Customer App has no map yet, so a customer adds the phone's position once, at the address.

## Limits of this version

- `FUTURE` settings are validated and versioned but no code reads them yet.
- No setting exists, because the behaviour is not built, for: automatic reassignment, automatic payouts,
  configurable complaint categories, a UPI on/off switch, and a full
  maintenance screen with a message the operator writes (`app.maintenance-mode` pauses new bookings, sign-ups and
  going online; the apps show a fixed message).
- Worker level changes worker pay, not the customer price.
- A service-specific worker qualification exists only as `worker.high-risk-services`.
- Coupons and zones are still managed in their own tables and are not versioned.
- The availability screen shows global values; the booking bill is authoritative for scoped prices.
- Option-table prices can be overridden per duration (`pricing.*-option-prices`); new durations cannot be added.
- Extra services can have a category (`extra_services.category_id`), but none is mapped yet.

## Settings

116 settings: 73 FULL, 38 PARTIAL, 5 FUTURE. 115 are in the table below and 39 are message templates.
`bp` is basis points, `paise` is 1/100 of a rupee, and `-1` means "not decided". The message templates are PARTIAL (delivery is simulated), `notifications.template.<type>.<language>`,
all checked by `everyMessageTemplateIsTheTextThatIsSent`.

**Proved by** names the test that changes the setting and sees the behaviour change: `A` is
`ConfigurationAuditIntegrationTest`, `B` is `SettingBehaviourIntegrationTest`. The `pricing.*` rows are
checked on the quote the booking is made from. `FULL` means the backend acts on the value; it does not mean
an app screen or a real provider exists. What each `FUTURE` setting waits for is in
[open decisions](open-decisions.md).

| Setting | Shipped value | Scopes | Two people | Status | Note | Proved by |
|---|---|---|---|---|---|---|
| `pricing.model` | OPTION_TABLE | global, city, zone, category, service | yes | PARTIAL | The apps list the prices of the option table | A: pricingPayAndPolicySettingsChangeWhatABookingFreezes |
| `pricing.hourly-paise` | 0 | global, city, zone, category, service | yes | FULL |  | A: pricingPayAndPolicySettingsChangeWhatABookingFreezes |
| `pricing.instant-option-prices` | (empty) | global, city, zone, category, service | yes | PARTIAL | Check that the customer app shows the prices the API returns | A: pricingPayAndPolicySettingsChangeWhatABookingFreezes |
| `pricing.schedule-option-prices` | (empty) | global, city, zone, category, service | yes | PARTIAL | Check that the customer app shows the prices the API returns | A: pricingPayAndPolicySettingsChangeWhatABookingFreezes |
| `pricing.extend-option-prices` | (empty) | global, city, zone, category, service | yes | PARTIAL | Check that the customer app shows the prices the API returns | A: pricingPayAndPolicySettingsChangeWhatABookingFreezes |
| `pricing.platform-fee-paise` | 1000 | global, city, zone, category, service | yes | FULL |  | A: pricingPayAndPolicySettingsChangeWhatABookingFreezes |
| `pricing.tax-mode` | EXCLUSIVE | global | yes | PARTIAL | The customer app adds tax and fee on top of the price | A: pricingPayAndPolicySettingsChangeWhatABookingFreezes |
| `pricing.service-tax-bp` | 500 | global | yes | FULL |  | A: pricingPayAndPolicySettingsChangeWhatABookingFreezes |
| `pricing.fee-tax-bp` | 1800 | global | yes | FULL |  | A: pricingPayAndPolicySettingsChangeWhatABookingFreezes |
| `pricing.minimum-charge-paise` | 0 | global, city, zone, category, service | yes | FULL |  | A: pricingPayAndPolicySettingsChangeWhatABookingFreezes |
| `pricing.peak-surcharge-paise` | 1000 | global, city, zone, category, service | yes | FULL |  | A: pricingPayAndPolicySettingsChangeWhatABookingFreezes |
| `pricing.peak-windows` | 420-540,1080-1200 | global, city, zone | yes | FULL |  | A: pricingPayAndPolicySettingsChangeWhatABookingFreezes |
| `pricing.weekend-surcharge-paise` | 0 | global, city, zone, category, service | yes | FULL |  | A: pricingPayAndPolicySettingsChangeWhatABookingFreezes |
| `pricing.festival-dates` | (empty) | global, city, zone | yes | FULL |  | A: pricingPayAndPolicySettingsChangeWhatABookingFreezes |
| `pricing.festival-surcharge-paise` | 0 | global, city, zone, category, service | yes | FULL |  | A: pricingPayAndPolicySettingsChangeWhatABookingFreezes |
| `pricing.surge-bp` | 0 | global, city, zone, category, service | yes | FULL |  | A: pricingPayAndPolicySettingsChangeWhatABookingFreezes |
| `pricing.travel-slabs` | (empty) | global, city, zone | yes | PARTIAL | The customer app bill has no travel line | A: pricingPayAndPolicySettingsChangeWhatABookingFreezes |
| `pricing.travel-reference` | NONE | global, city, zone | yes | PARTIAL | Only the zone centre can be the reference point | A: pricingPayAndPolicySettingsChangeWhatABookingFreezes |
| `pricing.travel-worker-share-bp` | -1 | global, city, zone | yes | FULL |  | A: pricingPayAndPolicySettingsChangeWhatABookingFreezes |
| `pricing.gateway-expense-bp` | 0 | global | yes | PARTIAL | An estimate for previews and reports; no gateway is connected | A: pricingPayAndPolicySettingsChangeWhatABookingFreezes |
| `offers.coupon-floor-paise` | 100 | global | yes | FULL |  | B: theCouponFloorAndTheAutomaticFirstBookingCouponAreApplied |
| `offers.discount-funding` | SHARED | global | yes | FULL |  | B: workerPayFollowsTheConfiguredModel |
| `offers.first-booking-coupon` | (empty) | global | yes | PARTIAL | The bill would show a discount the customer did not type | B: theCouponFloorAndTheAutomaticFirstBookingCouponAreApplied |
| `pay.model` | LEVEL_RATE | global, city, zone, category, service | yes | PARTIAL | The worker app shows a rate card | B: workerPayFollowsTheConfiguredModel |
| `pay.platform-commission-bp` | 1000 | global, city, zone, category, service, level, worker | yes | FULL |  | B: workerPayFollowsTheConfiguredModel |
| `pay.platform-fixed-paise` | 0 | global, city, zone, category, service, level, worker | yes | FULL |  | B: workerPayFollowsTheConfiguredModel |
| `pay.worker-hourly-paise` | 0 | global, city, zone, category, service, level, worker | yes | FULL |  | B: workerPayFollowsTheConfiguredModel |
| `pay.level-weekday-hourly-paise` | per level (rate card) | global, city, zone, level, worker | yes | FULL |  | B: workerPayFollowsTheConfiguredModel |
| `pay.level-weekend-hourly-paise` | per level (rate card) | global, city, zone, level, worker | yes | FULL |  | B: workerPayFollowsTheConfiguredModel |
| `worker.level-coins-needed` | per level (rate card) | global, level | yes | FULL |  | B: coinsNeededDecideAnExpertsLevel |
| `booking.instant-enabled` | true | global, city, zone, category, service |  | FULL |  | A: switchesStopNewWorkWithoutTouchingTheRest |
| `booking.scheduled-enabled` | true | global, city, zone, category, service |  | FULL |  | B: scheduledBookingsCanBeSwitchedOffAlone |
| `booking.service-available` | true | global, city, zone, category, service |  | FULL |  | A: switchesStopNewWorkWithoutTouchingTheRest |
| `app.new-bookings-enabled` | true | global, city, zone | yes | FULL |  | A: switchesStopNewWorkWithoutTouchingTheRest |
| `booking.min-minutes` | 30 | global, city, zone, category, service | yes | FULL |  | A: pricingPayAndPolicySettingsChangeWhatABookingFreezes |
| `booking.max-minutes` | 480 | global, city, zone, category, service | yes | FULL |  | A: pricingPayAndPolicySettingsChangeWhatABookingFreezes |
| `booking.slot-interval-minutes` | 30 | global |  | PARTIAL | The schedule screen draws half-hour slots | A: scheduleSettingsChangeTheSlotsOffered |
| `booking.first-slot-minute` | 420 | global, city, zone |  | FULL |  | A: scheduleSettingsChangeTheSlotsOffered |
| `booking.last-slot-minute` | 1230 | global, city, zone |  | FULL |  | A: scheduleSettingsChangeTheSlotsOffered |
| `booking.bookable-days` | 7 | global |  | FULL |  | A: scheduleSettingsChangeTheSlotsOffered |
| `booking.same-day-lead-minutes` | 60 | global, city, zone |  | FULL |  | A: scheduleSettingsChangeTheSlotsOffered |
| `booking.enforce-operating-hours` | false | global, city, zone |  | FULL |  | A: scheduleSettingsChangeTheSlotsOffered |
| `booking.opens-at-hour` | 6 | global, city, zone |  | FULL |  | A: scheduleSettingsChangeTheSlotsOffered |
| `booking.closes-at-hour` | 22 | global, city, zone |  | FULL |  | A: scheduleSettingsChangeTheSlotsOffered |
| `booking.max-extra-minutes` | 240 | global, city, zone, category, service |  | FULL |  | B: extensionLimitCompletionCodeAndComplaintWindowAreEnforced |
| `booking.reschedule-limit` | 1 | global, city, zone, category, service | yes | FULL |  | B: theRescheduleLimitIsEnforced |
| `booking.payment-window-minutes` | 30 | global |  | FULL |  | A: walletBonusAndPaymentWindowAreRead |
| `booking.unassigned-timeout-minutes` | 60 | global |  | FULL |  | B: defaultArrivalTimeAndBothWaitingLimitsAreUsed |
| `allocation.initial-radius-km` | 3 | global |  | FULL |  | B: searchRadiusExpansionAndLocationAgeDecideWhoIsOffered |
| `allocation.expanded-radius-km` | 5 | global |  | FULL |  | B: searchRadiusExpansionAndLocationAgeDecideWhoIsOffered |
| `allocation.expand-after-seconds` | 60 | global |  | FULL |  | B: searchRadiusExpansionAndLocationAgeDecideWhoIsOffered |
| `allocation.preferred-head-start-seconds` | 120 | global |  | FULL |  | B: headStartLeadTimeOfferLifeAndDailyLimitAreUsed |
| `allocation.offer-ttl-seconds` | 60 | global |  | FULL |  | B: headStartLeadTimeOfferLifeAndDailyLimitAreUsed |
| `allocation.timeout-seconds` | 300 | global |  | FULL |  | B: defaultArrivalTimeAndBothWaitingLimitsAreUsed |
| `allocation.dispatch-lead-minutes` | 30 | global |  | FULL |  | B: headStartLeadTimeOfferLifeAndDailyLimitAreUsed |
| `allocation.default-eta-minutes` | 10 | global |  | FULL |  | B: defaultArrivalTimeAndBothWaitingLimitsAreUsed |
| `allocation.location-fresh-seconds` | 60 | global |  | FULL |  | B: searchRadiusExpansionAndLocationAgeDecideWhoIsOffered |
| `allocation.max-daily-minutes` | 0 | global |  | FULL |  | B: headStartLeadTimeOfferLifeAndDailyLimitAreUsed |
| `allocation.weights` | 40,25,15,10,10 | global |  | FULL |  | B: rankingFollowsTheConfiguredWeights |
| `allocation.travel-buffer-minutes` | 0 | global |  | FUTURE | Stored and versioned; no feature reads it yet | nothing reads it |
| `allocation.arrival-target-minutes` | 30 | global |  | PARTIAL | Late arrivals are counted on the dashboard; nothing happens automatically | B: lateArrivalAndLowRatingThresholdsChangeTheDashboard |
| `cancellation.policy` | APP | global, city, zone, category, service | yes | PARTIAL | The apps print the cancellation text | B: theApprovedPolicyChargesItsOwnFeesOnceSwitchedOn |
| `cancellation.fee-paise` | 4900 | global, city, zone, category, service | yes | PARTIAL | The apps print the fee | B: theCurrentPolicyChargesTheConfiguredCancellationFees |
| `cancellation.free-before-minutes` | 120 | global, city, zone, category, service | yes | PARTIAL | The apps print the cut-off | B: theCurrentPolicyChargesTheConfiguredCancellationFees |
| `cancellation.arrived-fee-bp` | 10000 | global, city, zone, category, service | yes | PARTIAL | The apps say the full charge applies after arrival | B: theCurrentPolicyChargesTheConfiguredCancellationFees |
| `cancellation.approved-before-assignment-fee-paise` | -1 | global, city, zone, category, service | yes | FULL |  | B: theApprovedPolicyChargesItsOwnFeesOnceSwitchedOn |
| `cancellation.approved-after-acceptance-fee-paise` | -1 | global, city, zone, category, service | yes | FULL |  | B: theApprovedPolicyChargesItsOwnFeesOnceSwitchedOn |
| `cancellation.approved-free-before-minutes` | 30 | global, city, zone, category, service | yes | FULL |  | B: theApprovedPolicyChargesItsOwnFeesOnceSwitchedOn |
| `cancellation.approved-arrived-fee-bp` | 5000 | global, city, zone, category, service | yes | FULL |  | B: theApprovedPolicyChargesItsOwnFeesOnceSwitchedOn |
| `cancellation.customer-no-show-wait-minutes` | 15 | global, city, zone, category, service | yes | FULL |  | B: noShowWaitingTimesAndChargeAreEnforced |
| `cancellation.customer-no-show-charge-bp` | 5000 | global, city, zone, category, service | yes | FULL |  | B: noShowWaitingTimesAndChargeAreEnforced |
| `cancellation.worker-no-show-wait-minutes` | 15 | global, city, zone, category, service | yes | FULL |  | B: noShowWaitingTimesAndChargeAreEnforced |
| `cancellation.complaint-window-hours` | 24 | global, city, zone, category, service | yes | FULL |  | B: extensionLimitCompletionCodeAndComplaintWindowAreEnforced |
| `cancellation.fee-worker-share-bp` | 0 | global, city, zone, category, service | yes | FULL |  | A: anExpertsShareOfACancellationFeeIsFrozenAndPaidOnce |
| `tips.min-paise` | 1000 | global | yes | FULL |  | B: tipLimitsAndTipWindowAreEnforced |
| `tips.max-paise` | 200000 | global | yes | FULL |  | B: tipLimitsAndTipWindowAreEnforced |
| `tips.window-days` | 7 | global |  | FULL |  | B: tipLimitsAndTipWindowAreEnforced |
| `payments.wallet-top-up-enabled` | true | global | yes | PARTIAL | The customer app offers adding money | A: switchesStopNewWorkWithoutTouchingTheRest |
| `payments.top-up-bonus-threshold-paise` | 50000 | global | yes | PARTIAL | The wallet screen advertises the bonus | A: walletBonusAndPaymentWindowAreRead |
| `payments.top-up-bonus-percent` | 5 | global | yes | PARTIAL | The wallet screen advertises the bonus | A: walletBonusAndPaymentWindowAreRead |
| `payout.early-percent` | 60 | global | yes | FULL |  | B: earlyPayoutShareStepTaxRatesAndAccountHoldAreUsed |
| `payout.early-step-paise` | 5000 | global | yes | FULL |  | B: earlyPayoutShareStepTaxRatesAndAccountHoldAreUsed |
| `payout.tds-with-pan-bp` | 100 | global | yes | FULL |  | B: earlyPayoutShareStepTaxRatesAndAccountHoldAreUsed |
| `payout.tds-without-pan-bp` | 2000 | global | yes | FULL |  | B: earlyPayoutShareStepTaxRatesAndAccountHoldAreUsed |
| `payout.destination-hold-hours` | 24 | global | yes | FULL |  | B: earlyPayoutShareStepTaxRatesAndAccountHoldAreUsed |
| `payout.frequency` | WEEKLY | global | yes | FUTURE | Stored and versioned; no feature reads it yet | nothing reads it |
| `payout.minimum-paise` | 0 | global | yes | FULL |  | A: payoutMinimumReviewThresholdAndRefundLimitAreEnforced |
| `payout.refund-approval-limit-paise` | 0 | global | yes | FULL |  | B: refundsAboveTheLimitNeedFinanceOrASuperAdministrator |
| `payout.suspicious-review-threshold-paise` | 0 | global | yes | FULL |  | A: payoutMinimumReviewThresholdAndRefundLimitAreEnforced |
| `worker.police-required-for-all` | true | global | yes | PARTIAL | The worker app demands a police certificate from everyone | B: documentRequirementsDecideWhoMayWork |
| `worker.min-references` | 2 | global | yes | FULL |  | B: sensitiveServicesNeedTheConfiguredReferences |
| `worker.document-valid-days` | 365 | global | yes | FULL |  | B: documentRequirementsDecideWhoMayWork |
| `worker.strict-onboarding` | false | global | yes | PARTIAL | The worker app has no screens for the extra checks | B: documentRequirementsDecideWhoMayWork |
| `worker.high-risk-services` | Baby care,Elder care | global | yes | FULL |  | B: sensitiveServicesNeedTheConfiguredReferences |
| `worker.referral-reward-paise` | 0 | global | yes | FUTURE | Stored and versioned; no feature reads it yet | nothing reads it |
| `worker.incentive-paise` | 0 | global | yes | FUTURE | Stored and versioned; no feature reads it yet | nothing reads it |
| `offers.customer-referral-reward-paise` | 0 | global | yes | FUTURE | Stored and versioned; no feature reads it yet | nothing reads it |
| `visit.completion-code-required` | false | global | yes | PARTIAL | The worker app must ask the customer for the completion code | B: extensionLimitCompletionCodeAndComplaintWindowAreEnforced |
| `visit.extension-approval-required` | false | global | yes | PARTIAL | Apps older than Step 8 cannot ask for or answer an approval | B: extraTimeWaitsForTheExpertWhenApprovalIsRequired |
| `safety.sos-acknowledge-minutes` | 5 | global | yes | PARTIAL | An alert not acknowledged in this time is marked overdue on the dashboard; no message is sent | B: anUnacknowledgedAlertBecomesOverdue |
| `safety.overdue-after-minutes` | 30 | global | yes | PARTIAL | Alerts are recorded; message delivery is simulated | B: reminderAndOverdueTimesDecideWhenPeopleAreTold |
| `safety.check-in-interval-minutes` | 60 | global | yes | PARTIAL | Both apps ask during an open visit, and only when the feature flag safety-check-prompts=on (checked on a phone in Step 8); nothing is asked while the app is closed | B: featureFlagsSwitchOptionalFeaturesOnTheServerToo |
| `safety.emergency-contact` | (empty) | global | yes | PARTIAL | Both apps show it on the emergency contacts screen; nothing dials it automatically | A: theAppsCanReadPublicSettingsWithoutSigningIn |
| `safety.rating-review-threshold-tenths` | 35 | global |  | PARTIAL | Experts below it are counted on the dashboard; nothing happens automatically | B: lateArrivalAndLowRatingThresholdsChangeTheDashboard |
| `safety.escalation-hours` | 24 | global |  | PARTIAL | Older open cases are counted on the dashboard; nothing happens automatically | A: dashboardThresholdsDecideWhatIsCounted |
| `notifications.reminder-before-minutes` | 30 | global |  | FULL |  | B: reminderAndOverdueTimesDecideWhenPeopleAreTold |
| `notifications.document-expiry-reminder-days` | 30 | global |  | PARTIAL | Documents expiring in this time are counted on the dashboard; no reminder is sent; nothing happens automatically | A: dashboardThresholdsDecideWhatIsCounted |
| `zones.require-coordinates` | true | global | yes | PARTIAL | Off lets an address without a location skip the service area, local prices and travel charges | A: switchesStopNewWorkWithoutTouchingTheRest |
| `app.maintenance-mode` | false | global | yes | PARTIAL | Both apps show a maintenance screen; live visits and SOS keep working | B: maintenanceStopsNewWorkButNotAVisitAlreadyBooked |
| `app.registration-enabled` | true | global | yes | FULL |  | A: switchesStopNewWorkWithoutTouchingTheRest |
| `app.min-customer-version` | (empty) | global |  | PARTIAL | Both apps block themselves below this version when the update is mandatory; the backend does not refuse old versions | A: theAppsCanReadPublicSettingsWithoutSigningIn |
| `app.min-worker-version` | (empty) | global |  | PARTIAL | Both apps block themselves below this version when the update is mandatory; the backend does not refuse old versions | A: theAppsCanReadPublicSettingsWithoutSigningIn |
| `app.update-mandatory` | false | global |  | PARTIAL | Both apps block themselves below this version when the update is mandatory; the backend does not refuse old versions | A: theAppsCanReadPublicSettingsWithoutSigningIn |
| `app.terms-version` | (empty) | global | yes | PARTIAL | Both apps ask for acceptance of a new version; the legal text itself is not served | A: theAppsCanReadPublicSettingsWithoutSigningIn |
| `app.privacy-version` | (empty) | global | yes | PARTIAL | Both apps ask for acceptance of a new version; the legal text itself is not served | A: theAppsCanReadPublicSettingsWithoutSigningIn |
| `app.feature-flags` | (empty) | global |  | PARTIAL | name=on or name=off, comma separated. Known names: chat, visit-sharing (on unless off), safety-check-prompts (off unless on) | A: theAppsCanReadPublicSettingsWithoutSigningIn |
