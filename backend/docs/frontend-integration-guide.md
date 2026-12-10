# Frontend integration guide

For the Flutter developer. No frontend file was changed by the backend work; everything the apps need to
change is listed here. Exact request and response bodies, auth and error codes for every endpoint are in
[api-reference.md](api-reference.md) (captured from the running server), with
[openapi.json](openapi.json) and a [Postman collection](postman/HerCare.postman_collection.json).

## 1. Needed once, in both apps

| Topic | What to do |
|---|---|
| Base URL | `http://10.0.2.2:8080/api/v1` on the Android emulator, the PC's LAN IP on a phone, HTTPS in production. |
| Envelope | Read `data` when `success` is true, else `error.code` / `error.message` / `error.details` (field messages). `data` is absent when there is nothing to return. |
| Tokens | Keep access (15 min) and refresh (30 days) tokens in secure storage. On 401 call `POST /auth/refresh` once, store **both** new tokens, retry. A refresh token works once; run refreshes one at a time. If refresh fails, sign out. |
| Roles | The customer app signs in with `/auth/verify-otp`, the worker app with `/auth/worker/verify-otp`. A token of one app is refused (403) by the other's endpoints. |
| Idempotency | Send `Idempotency-Key: <uuid>` on: `POST /bookings`, `/bookings/{id}/pay`, `/bookings/{id}/extend`, `/wallet/topups`, `/experts/me/payouts/early`. New key per user action; same key when retrying it. |
| OTP | Call `POST /auth/send-otp` when the OTP screen opens and on resend. In dev the code is printed in the backend console. |
| Money and time | Rupees, possibly with decimals (tax: 168.25): use `num`, not `int`. Timestamps are UTC ISO-8601; show them in local time. |
| States | Every screen needs loading, empty and error states. Codes worth special text: `RATE_LIMITED`, `INSUFFICIENT_BALANCE`, `SLOT_UNAVAILABLE`, `INVALID_STATE`, `SMS_UNAVAILABLE`, `PAYMENT_UNAVAILABLE`, `KYC_REQUIRED`. |
| Android | Dev builds over plain HTTP need cleartext traffic allowed for the debug build only. |

The worker app has no HTTP or secure-storage dependency yet; it also needs a camera/image picker (KYC and
job photos) and, for distance and SOS, a location package.

## 2. Customer app (`mobile/customer_app/lib/features/`)

| Screen (file) | Action | Endpoint(s) | Required frontend change |
|---|---|---|---|
| Splash `auth/presentation/splash_screen.dart` | restore session | `GET /users/me`, `POST /auth/refresh` | Load stored tokens; go home or login. |
| Login `auth/presentation/login_screen.dart` | is the number registered | `POST /auth/check-phone` | Replace `lookupName()`; the answer is only `registered`. |
| Sign-up `auth/presentation/signup_screen.dart` | collect name and email | none until OTP | Pass name and email to verify-otp. |
| OTP `auth/presentation/otp_screen.dart` | send, resend, verify | `POST /auth/send-otp`, `/auth/verify-otp` | Remove the local "any code but 0000" check; handle `OTP_INVALID`, `OTP_LOCKED`. |
| Success `auth/presentation/success_screen.dart` | greet | none | Name comes from `data.user.name`. |
| Home shell / home `home/presentation/home_shell.dart`, `home_tab.dart` | services, active visit | `GET /catalog/categories`, `/catalog/extras`, `/bookings` | Replace demo lists; keep icons and art local, keyed by `id` or title. |
| Search `services/presentation/search_screen.dart` | find a service | same catalog calls | Filter on the device. |
| Explore `services/presentation/explore_screen.dart` | all services | `GET /catalog/categories`, `/catalog/extras`, `/catalog/tasks` | |
| Service detail `services/presentation/service_detail_screen.dart` | details | `GET /catalog/categories/{id}` | `reviews` is empty (written reviews are not collected): handle the empty state. |
| Inclusions `booking/presentation/inclusions_sheet.dart` | task lists | `GET /catalog/tasks` | |
| Book sheet `booking/presentation/book_sheet.dart` | choose instant or schedule | navigation | `serviceTitle` sent later must equal a catalog title or `Home help`. |
| Schedule `booking/presentation/schedule_screen.dart` | day, slot, length | `GET /booking/availability?date=` | Use server slots, prices and surcharge. |
| Instant `booking/presentation/instant_screen.dart` (`instant_map.dart`) | helpers online | `GET /booking/instant/availability` | List can be empty; `rating` can be null; `mapX/mapY` are decorative; ETA is a fixed estimate. |
| Checkout `booking/presentation/checkout_screen.dart` | create booking, bill | `POST /bookings` | Show `data.bill` from the server. Needs a saved address first. Never send a price. |
| Payment options `booking/presentation/payment_options_screen.dart` | pay | `POST /bookings/{id}/pay` | `{"method":"WALLET"}` or `{"method":"UPI","upiApp":"gpay"}` or `upiId`. Cards, net banking, pay later stay "coming soon". |
| Payment status `booking/presentation/payment_status_screen.dart` | result, retry | `GET /payments/{id}` | UPI starts `PENDING`: poll until `SUCCEEDED` or `FAILED`. Dev: `/sandbox-complete`. Opening the UPI app waits for the gateway choice. |
| Bookings `booking/presentation/bookings_tab.dart` | list | `GET /bookings` | Use `appStatus`. Unpaid drafts are not listed. |
| Booking detail `booking/presentation/booking_detail_screen.dart` | live visit, codes, expert | `GET /bookings/{id}` (poll about every 10 s) | Codes are 4 digits (demo check-out code has 3). `expert` is null until assigned; phone only while live. |
| Booking sheets `booking/presentation/booking_sheets.dart` | cancel | `POST /bookings/{id}/cancel` | Show `data.cancellation.fee` and `refund` before confirming. Reschedule stays "coming soon". |
| Extend `booking/presentation/extend_sheet.dart` | add time | `GET /booking/extend-options`, `POST /bookings/{id}/extend` | |
| Rating `booking/presentation/rating_sheet.dart` | stars, favourite | `POST /bookings/{id}/rating`, `PUT /bookings/{id}/favourite` | Rating is accepted once. |
| Experts `account/presentation/experts_screen.dart` | visited | `GET /customers/me/experts` | |
| Favourites `account/presentation/favourites_screen.dart` | toggle | `PUT /customers/me/experts/{id}/favourite` | |
| Account `account/presentation/account_tab.dart` | summary | `GET /users/me`, `/users/me/addresses` | |
| Edit profile `account/presentation/edit_profile_sheet.dart` | save | `PATCH /users/me` | |
| Saved addresses `account/presentation/saved_addresses_sheet.dart` | add, edit, select, delete | `/users/me/addresses...` | Every call returns the whole list. The last address cannot be deleted. Send coordinates when available. |
| Wallet `account/presentation/wallet_screen.dart` | balance, history, add money | `GET /wallet`, `POST /wallet/topups`, `GET /payments/{id}` | Top-up needs a UPI choice; balance changes only after success. |
| Offers `account/presentation/offers_tab.dart` | list, invite | `GET /offers` | See decision D1. Referral invite has no backend (D2). |
| Help `account/presentation/help_screen.dart` | FAQ, visits, refunds | `GET /support/faq`, `/bookings`, `/refunds` | |
| Support chat `account/presentation/support_chat_screen.dart` | messages | `GET` / `POST /support/messages` | Poll for agent replies. |
| Manage account `account/presentation/manage_account_screen.dart` | log out | `POST /auth/logout` | Then clear tokens. Terms, privacy, manage data stay "coming soon". |

## 3. Worker app (`mobile/worker_app/lib/features/`)

| Screen (file) | Action | Endpoint(s) | Required frontend change |
|---|---|---|---|
| Splash `auth/presentation/splash_screen.dart` | restore | `GET /experts/me` | Route by `profileComplete` and `documents`. |
| Login `auth/presentation/login_screen.dart` | phone | `POST /auth/worker/check-phone`, `/auth/send-otp` | Replace `isRegistered`. |
| OTP `auth/presentation/otp_screen.dart` | verify | `POST /auth/worker/verify-otp` | |
| Language `onboarding/presentation/language_screen.dart` | choose | `PUT /experts/me/language` | |
| Profile setup `onboarding/presentation/profile_setup_screen.dart` | name, area, skills | `PUT /experts/me/profile` | Skill ids are the `HomeTask` names. |
| Documents `onboarding/presentation/documents_screen.dart` | upload | `POST /experts/me/documents/{aadhaar\|pan\|photo\|police}` (multipart `file`) | Real photo capture, JPEG/PNG up to 5 MB. Rejected shows as `missing`; show `documentNotes[type]` from `GET /experts/me` as the reason (done in Step 8). |
| Home shell / home `home/presentation/home_shell.dart`, `home_tab.dart`, `alert_carousel.dart` | online, today | `PUT /experts/me/availability`, `/location`, `GET /experts/me/today`, `/experts/me` | Handle `KYC_REQUIRED`. Send location while online. |
| Offer sheet `jobs/presentation/job_offer_sheet.dart` (`offer_dispatcher.dart`) | receive, answer | `GET /experts/me/offers/current`, `POST .../accept`, `.../decline` | Replace the demo dispatcher with polling about every 5 s while online; use `answerWithinSeconds`. No push yet. |
| Job `jobs/presentation/job_screen.dart` | arrive, photos, code, tasks, finish | `GET /experts/me/jobs/active`, `POST .../arrive`, `.../photos/before`, `.../start`, `PUT .../tasks`, `POST .../photos/after`, `.../complete` | Remove demo code `1234`. Maps button can use `latitude/longitude`. Masked calls and chat have no backend (D4). |
| Job done `jobs/presentation/job_done_view.dart` | rate customer | `POST .../customer-rating` | |
| Earnings `earnings/presentation/earnings_tab.dart` | month, week | `GET /experts/me/earnings?monthsBack=` | `earlyPayout` means all money already paid out this month, weekly included: consider relabelling "Paid out". |
| Payouts `earnings/presentation/payouts_screen.dart` | history | `GET /experts/me/payouts` | |
| Early payout `earnings/presentation/early_payout_screen.dart` | withdraw | `POST /experts/me/payouts/early` | Use `earlyLimit`, `earlyStep`. Status starts `processing`. |
| Bank `earnings/presentation/bank_screen.dart` | link account | `PUT /experts/me/payout-account` | Only a masked value comes back. |
| Rate card `earnings/presentation/rate_card_screen.dart` | rates | `GET /experts/me/rate-card` | |
| Profile `profile/presentation/profile_tab.dart` | details, logout | `GET /experts/me`, `POST /auth/logout` | |
| Performance `profile/presentation/performance_screen.dart` | ratings | `GET /experts/me/ratings` | `loved` is empty; counts can all be zero. |
| Coins `rewards/presentation/coins_screen.dart` | history | `GET /experts/me/coins?month=` | |
| Level `rewards/presentation/level_screen.dart` | progress | `GET /experts/me/coins`, `/rate-card` | |
| Attendance `shifts/presentation/attendance_screen.dart` | tomorrow, history | `GET /experts/me/shifts`, `PUT /experts/me/attendance/tomorrow` | |
| Leave `shifts/presentation/leave_screen.dart` | apply | `POST /experts/me/leaves` | Non-period leave stays pending until operations decide. |
| Overtime `shifts/presentation/overtime_screen.dart` | take, drop | `GET /experts/me/overtime`, `PUT`/`DELETE .../{slot}` | Handle `full`. |
| Emergency `shifts/presentation/emergency_screen.dart` | end shift | `POST /experts/me/emergency-logout` | |
| SOS `support/presentation/sos_sheet.dart` | alert | `POST /experts/me/sos` | Keep the phone call; send coordinates. "Share location" can use the same call. |
| Help `support/presentation/help_screen.dart` | call, chat, SOS | SOS only | Call is a phone link (needs the real number). Chat has no backend (D4). |
| Training `support/presentation/training_screen.dart` | lessons | `GET /experts/me/courses`, `POST .../{id}/lessons` | |
| Shop `shop/presentation/shop_screen.dart` | order | `GET /experts/me/shop`, `POST .../orders` | |
| Refer `refer/presentation/refer_tab.dart` | invite | `GET` / `POST /experts/me/referrals` | The code to copy can be `expertId`. |
| Insurance `benefits/presentation/insurance_screen.dart` | policy, nominee | `GET /experts/me/insurance`, `PUT /experts/me/nominee` | Policies may be empty until operations add them. |
| Hospitals `benefits/presentation/hospitals_screen.dart` | search | `GET /experts/hospitals?q=` | `distanceKm` null without location. |
| Updates `updates/presentation/updates_tab.dart` | news, stories | `GET /experts/me/updates` | |

## 4. Admin web

The dashboard is a "coming soon" placeholder, so no admin screen consumes anything yet. The `/admin/**`
endpoints exist because the apps depend on operations work: document review, payouts, leave decisions,
support replies, safety alerts. Until a UI exists, use Swagger or Postman.

## 5. Decisions needed from the product owners

| # | Gap between the app and what can be built today | What the backend does now |
|---|---|---|
| D1 | The Offers tab said FIRST20 was "applied automatically at checkout" and the home banner said `HERCARE20`. | Resolved in the Step 8 completion: the apps show an offer only when `GET /offers` returns it, and it comes only from an active coupon an administrator marked for the app. No claim is bundled in server mode. |
| D2 | Customer referral promises a reward but has no code entry. | Not built. The apps no longer show any referral amount when a server is used. |
| D3 | Reschedule, cards, net banking, pay later are "coming soon". | Not built. |
| D4 | Worker chat and masked calls are demo toasts. | Not built; telephony and chat need a provider. |
| D5 | How worker pay and coins are earned is only partly visible. | Pay = rate card hourly for the coin level, pro rata. Coins: 3 per five-star visit, 5 after six consecutive working days, 2 for going online before 8 am. Please confirm. |

## 6. Step 8 state

Sections 2 to 4 are the plan the apps were built from; the apps and the Admin Dashboard now call the
backend. The endpoints and fields added since are listed under "Added in Step 8" in
[the API reference](api-reference.md), and what is still not connected is in
[backend gaps](../../admin-web/docs/backend-gaps.md).
