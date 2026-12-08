# Business configuration

Business rules are stored as versioned settings in PostgreSQL (`config_versions`, migration V14). With no
rows in that table, the backend behaves as it did before V14: every setting falls back to its shipped value,
taken from the application properties.

Status: domain, database, pricing engine and internal services are built. There is **no HTTP API yet**
(Step 5), so an administrator cannot change a setting from outside the backend.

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

- Verified locally: the Java path only (no PostGIS on the development machine).
- **Not verified:** the PostGIS query and indexes. The CI job with PostGIS runs them after a push.
- Existing zone circles are `PROVISIONAL`, not approved boundaries.
- Addresses without coordinates are still accepted (`zones.require-coordinates` is false).

## Limits of this version

- "Stored only" settings are validated and versioned but no code reads them yet.
- No setting exists, because the behaviour is not built, for: automatic reassignment, automatic payouts,
  worker approval of extensions, configurable complaint categories, a UPI on/off switch, and a full
  maintenance mode (`app.new-bookings-enabled` stops new bookings only).
- Worker level changes worker pay, not the customer price.
- A service-specific worker qualification exists only as `worker.high-risk-services`.
- Coupons and zones are still managed in their own tables and are not versioned.
- The availability screen shows global values; the booking bill is authoritative for scoped prices.
- Extra services can have a category (`extra_services.category_id`), but none is mapped yet.

## Needed in Step 5

- Admin API: setting list, effective value, draft, submit, approve, reject, withdraw, rollback, history.
- Separate permissions for finance and operations in `AdminPermissionFilter`.
- A request field for the "apps are ready" confirmation.
- A zone boundary endpoint with administrator checks (`ZoneService.boundary` has none itself).
- Price preview and booking breakdown endpoints.
- Mapping of extra services to categories, API documentation and tests.

## Settings

`bp` is basis points, `paise` is 1/100 of a rupee, and `-1` means "not decided". Besides the settings below
there are 36 message templates, `notifications.template.<type>.<language>`.

| Setting | Shipped value | Scopes | Two people | Used today | Apps must be ready |
|---|---|---|---|---|---|
| `pricing.model` | OPTION_TABLE | global, city, zone, category, service | yes | yes | The apps list the prices of the option table |
| `pricing.hourly-paise` | 0 | global, city, zone, category, service | yes | yes |  |
| `pricing.platform-fee-paise` | 1000 | global, city, zone, category, service | yes | yes |  |
| `pricing.tax-mode` | EXCLUSIVE | global | yes | yes | The customer app adds tax and fee on top of the price |
| `pricing.service-tax-bp` | 500 | global | yes | yes |  |
| `pricing.fee-tax-bp` | 1800 | global | yes | yes |  |
| `pricing.minimum-charge-paise` | 0 | global, city, zone, category, service | yes | yes |  |
| `pricing.peak-surcharge-paise` | 1000 | global, city, zone, category, service | yes | yes |  |
| `pricing.peak-windows` | 420-540, 1080-1200 | global, city, zone | yes | yes |  |
| `pricing.weekend-surcharge-paise` | 0 | global, city, zone, category, service | yes | yes |  |
| `pricing.festival-dates` | (empty) | global, city, zone | yes | yes |  |
| `pricing.festival-surcharge-paise` | 0 | global, city, zone, category, service | yes | yes |  |
| `pricing.surge-bp` | 0 | global, city, zone, category, service | yes | yes |  |
| `pricing.travel-slabs` | (empty) | global, city, zone | yes | yes | The customer app bill has no travel line |
| `pricing.travel-reference` | NONE | global, city, zone | yes | yes |  |
| `pricing.travel-worker-share-bp` | -1 | global, city, zone | yes | yes |  |
| `pricing.gateway-expense-bp` | 0 | global | yes | yes |  |
| `offers.coupon-floor-paise` | 100 | global | yes | yes |  |
| `offers.discount-funding` | SHARED | global | yes | yes |  |
| `offers.first-booking-coupon` | (empty) | global | yes | yes | The bill would show a discount the customer did not type |
| `pay.model` | LEVEL_RATE | global, city, zone, category, service | yes | yes | The worker app shows a rate card |
| `pay.platform-commission-bp` | 1000 | global, city, zone, category, service, level, worker | yes | yes |  |
| `pay.platform-fixed-paise` | 0 | global, city, zone, category, service, level, worker | yes | yes |  |
| `pay.worker-hourly-paise` | 0 | global, city, zone, category, service, level, worker | yes | yes |  |
| `pay.level-weekday-hourly-paise` | per level (rate card) | global, city, zone, level, worker | yes | yes |  |
| `pay.level-weekend-hourly-paise` | per level (rate card) | global, city, zone, level, worker | yes | yes |  |
| `worker.level-coins-needed` | per level (rate card) | global, level | yes | yes |  |
| `booking.instant-enabled` | true | global, city, zone, category, service |  | yes |  |
| `booking.scheduled-enabled` | true | global, city, zone, category, service |  | yes |  |
| `booking.service-available` | true | global, city, zone, category, service |  | yes |  |
| `app.new-bookings-enabled` | true | global, city, zone | yes | yes |  |
| `booking.min-minutes` | 30 | global, city, zone, category, service | yes | yes |  |
| `booking.max-minutes` | 480 | global, city, zone, category, service | yes | yes |  |
| `booking.slot-interval-minutes` | 30 | global |  | yes | The schedule screen draws half-hour slots |
| `booking.first-slot-minute` | 420 | global, city, zone |  | yes |  |
| `booking.last-slot-minute` | 1230 | global, city, zone |  | yes |  |
| `booking.bookable-days` | 7 | global |  | yes |  |
| `booking.same-day-lead-minutes` | 60 | global, city, zone |  | yes |  |
| `booking.enforce-operating-hours` | true | global, city, zone |  | yes |  |
| `booking.opens-at-hour` | 6 | global, city, zone |  | yes |  |
| `booking.closes-at-hour` | 22 | global, city, zone |  | yes |  |
| `booking.max-extra-minutes` | 240 | global, city, zone, category, service |  | yes |  |
| `booking.reschedule-limit` | 1 | global, city, zone, category, service | yes | yes |  |
| `booking.payment-window-minutes` | 30 | global |  | yes |  |
| `booking.unassigned-timeout-minutes` | 60 | global |  | yes |  |
| `allocation.initial-radius-km` | 3 | global |  | yes |  |
| `allocation.expanded-radius-km` | 5 | global |  | yes |  |
| `allocation.expand-after-seconds` | 60 | global |  | yes |  |
| `allocation.preferred-head-start-seconds` | 120 | global |  | yes |  |
| `allocation.offer-ttl-seconds` | 60 | global |  | yes |  |
| `allocation.timeout-seconds` | 300 | global |  | yes |  |
| `allocation.dispatch-lead-minutes` | 30 | global |  | yes |  |
| `allocation.default-eta-minutes` | 10 | global |  | yes |  |
| `allocation.location-fresh-seconds` | 60 | global |  | yes |  |
| `allocation.max-daily-minutes` | 0 | global |  | yes |  |
| `allocation.weights` | 40,25,15,10,10 | global |  | yes |  |
| `allocation.travel-buffer-minutes` | 0 | global |  | **stored only** |  |
| `allocation.arrival-target-minutes` | 30 | global |  | **stored only** |  |
| `cancellation.policy` | APP | global, city, zone, category, service | yes | yes | The apps print the cancellation text |
| `cancellation.fee-paise` | 4900 | global, city, zone, category, service | yes | yes | The apps print the fee |
| `cancellation.free-before-minutes` | 120 | global, city, zone, category, service | yes | yes | The apps print the cut-off |
| `cancellation.arrived-fee-bp` | 10000 | global, city, zone, category, service | yes | yes | The apps say the full charge applies after arrival |
| `cancellation.approved-before-assignment-fee-paise` | -1 | global, city, zone, category, service | yes | yes |  |
| `cancellation.approved-after-acceptance-fee-paise` | -1 | global, city, zone, category, service | yes | yes |  |
| `cancellation.approved-free-before-minutes` | 30 | global, city, zone, category, service | yes | yes |  |
| `cancellation.approved-arrived-fee-bp` | 5000 | global, city, zone, category, service | yes | yes |  |
| `cancellation.customer-no-show-wait-minutes` | 15 | global, city, zone, category, service | yes | yes |  |
| `cancellation.customer-no-show-charge-bp` | 5000 | global, city, zone, category, service | yes | yes |  |
| `cancellation.worker-no-show-wait-minutes` | 15 | global, city, zone, category, service | yes | yes |  |
| `cancellation.complaint-window-hours` | 24 | global, city, zone, category, service | yes | yes |  |
| `cancellation.fee-worker-share-bp` | 0 | global | yes | **stored only** |  |
| `tips.min-paise` | 1000 | global | yes | yes |  |
| `tips.max-paise` | 200000 | global | yes | yes |  |
| `tips.window-days` | 7 | global |  | yes |  |
| `payments.wallet-top-up-enabled` | true | global | yes | yes | The customer app offers adding money |
| `payments.top-up-bonus-threshold-paise` | 50000 | global | yes | yes | The wallet screen advertises the bonus |
| `payments.top-up-bonus-percent` | 5 | global | yes | yes | The wallet screen advertises the bonus |
| `payout.early-percent` | 60 | global | yes | yes |  |
| `payout.early-step-paise` | 5000 | global | yes | yes |  |
| `payout.tds-with-pan-bp` | 100 | global | yes | yes |  |
| `payout.tds-without-pan-bp` | 2000 | global | yes | yes |  |
| `payout.destination-hold-hours` | 24 | global | yes | yes |  |
| `payout.frequency` | WEEKLY | global | yes | **stored only** |  |
| `payout.minimum-paise` | 0 | global | yes | **stored only** |  |
| `payout.refund-approval-limit-paise` | 0 | global | yes | **stored only** |  |
| `payout.suspicious-review-threshold-paise` | 0 | global | yes | **stored only** |  |
| `worker.police-required-for-all` | true | global | yes | yes | The worker app demands a police certificate from everyone |
| `worker.min-references` | 2 | global | yes | yes |  |
| `worker.document-valid-days` | 365 | global | yes | yes |  |
| `worker.strict-onboarding` | false | global | yes | yes | The worker app has no screens for the extra checks |
| `worker.high-risk-services` | Baby care, Elder care | global | yes | yes |  |
| `worker.referral-reward-paise` | 0 | global | yes | **stored only** |  |
| `worker.incentive-paise` | 0 | global | yes | **stored only** |  |
| `offers.customer-referral-reward-paise` | 0 | global | yes | **stored only** |  |
| `visit.completion-code-required` | false | global | yes | yes | The worker app never sends a completion code |
| `safety.overdue-after-minutes` | 30 | global | yes | yes |  |
| `safety.check-in-interval-minutes` | 60 | global | yes | **stored only** |  |
| `safety.emergency-contact` | (empty) | global | yes | **stored only** |  |
| `safety.rating-review-threshold-tenths` | 35 | global |  | **stored only** |  |
| `safety.escalation-hours` | 24 | global |  | **stored only** |  |
| `notifications.reminder-before-minutes` | 30 | global |  | yes |  |
| `notifications.document-expiry-reminder-days` | 30 | global |  | **stored only** |  |
| `zones.require-coordinates` | false | global | yes | yes | The address form sends no coordinates, so every app booking would be refused |
| `app.registration-enabled` | true | global | yes | yes |  |
| `app.min-customer-version` | (empty) | global |  | **stored only** |  |
| `app.min-worker-version` | (empty) | global |  | **stored only** |  |
| `app.update-mandatory` | false | global |  | **stored only** |  |
| `app.terms-version` | (empty) | global | yes | **stored only** |  |
| `app.privacy-version` | (empty) | global | yes | **stored only** |  |
| `app.feature-flags` | (empty) | global |  | **stored only** |  |
