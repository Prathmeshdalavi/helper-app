# Decisions needed: app behaviour against approved requirements

Nothing in the "Approved" column that contradicts the apps has been switched on. Fill in the last column;
the recommendation is advice, not a decision.

## Conflicts

| # | Existing app behaviour | Approved requirement | Recommended resolution | Affected | Decision |
|---|---|---|---|---|---|
| 1 | Four OTP boxes | Six-digit OTP | App moves to six boxes before launch. Until then production sign-in does not work with these apps | Auth, both apps | |
| 2 | Resend button after 15 s (Customer App) and 20 s (Worker App); the backend already refuses before 60 s | 60 s cooldown | Both app timers to 60 s | Auth, both apps | |
| 3 | 30-minute visits offered; extend by 15 or 45 | 60 to 480 minutes in 30-minute steps | Decide whether 30-minute visits are a product you want. If not: deactivate rows in `booking_options` and update app copy | Booking, pricing, customer app | |
| 4 | Free cancel until 2 h before, then ₹49; full charge after arrival | Free until 30 min before; 50% after arrival; amounts before and after acceptance not fixed | Fix the two amounts, change the app text, then set `rules.cancellation-policy=APPROVED` | Cancellation, refunds, reschedule cut-off, customer app | |
| 5 | Worker rate card by level | Worker gets 90% of pre-tax value | Choose one before launch; the rate card can pay more than a visit earns | Earnings, ledger, worker app | |
| 6 | Wallet and UPI | UPI-only prepaid | Keep UPI; decide what happens to wallet balances before removing the wallet (money owed to customers; legal advice) | Payments, wallet, customer app | |
| 7 | Fee and tax added on the bill | Prices include tax and fee | Needs new price list and tax advice | Pricing, receipts, customer app | |
| 8 | App prices (₹129 for an hour slot) | ₹99 per hour starting price | Confirm the price list; nothing was changed | Catalogue, pricing | |
| 9 | The Worker App never submits a completion code; the backend checks one only if sent | Completion OTP | Add code entry to the Worker App first, then make it mandatory (doing it earlier would stop every job from completing) | Jobs, worker app | |
| 10 | Police certificate needed by every worker | Optional for general services, mandatory for baby and elder care | Make it optional in the app first, then in the backend | Onboarding, worker app | |
| 11 | Customer extends a visit and it applies at once | Extension needs worker approval and availability | Add accept/decline screen in the worker app first | Booking, payments, both apps | |
| 12 | Offers screen says FIRST20 applies automatically | Coupons "where supported" | Either configure a real coupon and add a code field, or change the offer text. Nothing is discounted today | Coupons, customer app | |
| 13 | Address form sends no coordinates | Zone-based availability | App sends coordinates (map pin). Until then areas cannot be checked for app addresses | Zones, matching, customer app | |
| 14 | Worker app offers Kannada, Tamil, Telugu too | English, Hindi, Marathi | Keep the choice; those three receive English messages | Notifications | |

## Values chosen to build the feature (please confirm or change)

| Item | Value used | Setting |
|---|---|---|
| Customer no-show: wait and charge | 15 min, 50% (both approved). Note: a customer who cancels at the door pays 100% under the app text, but 50% if they simply do not answer | `visit.customer-no-show-percent` |
| Worker counted as no-show | 15 min after the promised time | `visit.worker-no-show-after` |
| Tip limits and window | ₹10 to ₹2,000, within 7 days, one per visit | `visit.tip-*` |
| Reschedule | once, same cut-off as free cancellation, only to a slot with the same price | |
| Overdue alert | 30 min past the visit's end | `visit.overdue-after` |
| References for baby and elder care | 2 verified | `visit.min-references` |
| Discount and worker pay | under the 90% model, pay is on the discounted price | |
| Coupon after a paid booking is cancelled | stays used | |
| Service area circles | Mumbai 22 km, Navi Mumbai 15 km, Thane 10 km around approximate centres | admin zones API |

## Raised by the hardening work

| Item | Behaviour today | Question | Decision |
|---|---|---|---|
| Retention of records after account deletion | Money, tax, safety, legal and expert identity records are kept with no end date | How long is each kept? (legal advice) | |
| Suspended expert and SOS | Refused, as before | Should a suspended expert still be able to raise an SOS? Recommended: yes | |
| No-show evidence | A server snapshot is stored; photos are optional; the charge does not depend on either | Must there be proof (location at the door, photo) before a charge? | |
| Deletion screens | API only | Add "Delete account" and "Download my data" to both apps (app stores and privacy law expect it) | |
| Admin web libraries | Known advisories (see security audit) | Friend upgrades `react-router` and `vite` | |

## Still undecided and not built

Travel charge reference distance; multi-service pricing; who receives cancellation and no-show fees;
charges to workers; referral rewards; GST invoice details (legal name, GSTIN, tax treatment).

## How configuration handles each conflict (V14)

The shipped value of every setting is the app behaviour. Changing it is a versioned proposal with approval; no
decision above has been taken or activated. Details: [business configuration](../backend/docs/business-configuration.md).

| Conflict | Setting | Shipped value |
|---|---|---|
| 1 OTP length | none: authentication security is not admin-editable | unchanged |
| 2 Resend cooldown | none: authentication security is not admin-editable | unchanged |
| 3 Duration limits | `booking.min-minutes`, `booking.max-minutes`, `booking.max-extra-minutes` | 30, 480, 240 |
| 4 Cancellation | `cancellation.policy` and fee settings | APP; two fees of the approved policy are undecided |
| 5 Worker pay | `pay.model` | LEVEL_RATE |
| 6 Wallet top-up | `payments.wallet-top-up-enabled` (spending a balance cannot be disabled) | true |
| 7 Tax | `pricing.tax-mode` | EXCLUSIVE |
| 8 Price list | `pricing.model` | OPTION_TABLE (HOURLY optional) |
| 9 Completion code | `visit.completion-code-required` | false |
| 10 Police certificate | `worker.police-required-for-all` (high-risk services always need it) | true |
| 11 Extension approval by worker | none: not built | not built |
| 12 First-booking offer | `offers.first-booking-coupon` | empty |
| 13 Coordinates | `zones.require-coordinates` | false |
| 14 Languages | `notifications.template.<type>.<language>` | en, hi, mr; others get English |
