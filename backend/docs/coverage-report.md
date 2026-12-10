# Backend coverage report

## Totals

| Item | Result |
|---|---|
| API operations | 204 (OpenAPI export) |
| Database | 16 Flyway migrations, 76 application tables |
| Backend tests (PostgreSQL 18, JDK 17 and 21) | 208 run, 0 failures, 0 errors (Step 6, local; not yet run in CI) |
| App integration | both apps are connected for their existing screens; features added in V11 and V12 have no screens |

Current classification by module: [module status](../../docs/module-status.md). The screen table below was
written before the apps were connected: read its last column ("Waiting for frontend") as historical.

## Verified locally

- Start, health, liveness, readiness; Swagger and OpenAPI in dev, absent in prod.
- Full customer and worker journey over real HTTP, including refresh rotation and logout.
- Role and ownership checks; concurrent payment, booking creation, offer, payout and overtime requests.
- Upgrade of copies of a V2 database holding accounts and a V12 database holding personal data to V13.
- No profile, or production with development values, refuses to start.
- Backup script and restore into a new database; restore refuses an existing one.
- Run script against a database owned by a non-superuser.

Step 6 results, defects and open items: [step6-verification](step6-verification.md).

## Checked by GitHub Actions

Results are in the job summary of each `backend` workflow run.

| Job | Java | Database |
|---|---|---|
| 1 | 17 | PostgreSQL 16 |
| 2 | 21 | PostgreSQL 17 |
| 3 | 21 | PostgreSQL 17 with PostGIS 3.5 |

Every job runs all tests (and fails if one is skipped or not found), publishes the counts and Maven reports,
scans dependencies, builds the image, runs it in production mode and checks health, the database connection,
all Flyway migrations and a restart.

**PostGIS:** in run 48031268945 (commit 2f6a4ac, V15) all three jobs passed with 166 tests each, 15 migrations, and the
PostGIS job ran the application's PostGIS zone path.

## Not verified

- Docker image and `docker compose` on the development machine (no Docker daemon there). CI covers the image, not compose.
- PostgreSQL 16 and 17 locally (local tests ran on 18); CI covers 16 and 17.
- Any real SMS, payment, payout, maps or push integration; penetration testing; load on a deployed environment.
- V16 and the Step 6 tests on PostgreSQL 16, 17 and PostGIS (needs a push).
- The apps on a physical phone against the V13 backend.

## Screen by screen

| Application | Frontend screen | Existing functionality | Required API | Database dependency | Implementation status | Testing status | Integration status |
|---|---|---|---|---|---|---|---|
| Customer | `auth/splash_screen` | Restore session | GET /users/me; POST /auth/refresh | users, refresh_tokens | Complete | Automated + live | Waiting for frontend |
| Customer | `auth/login_screen` | Registered check | POST /auth/check-phone | users, auth_rate_limits | Complete | Automated + live | Waiting for frontend |
| Customer | `auth/signup_screen` | Name and email | POST /auth/verify-otp | users | Complete | Automated + live | Waiting for frontend |
| Customer | `auth/otp_screen` | Send and verify OTP | POST /auth/send-otp, /verify-otp | otp_challenges, refresh_tokens | Complete; real SMS needs a provider | Automated + live | Waiting for frontend |
| Customer | `auth/success_screen` | Greeting (no data of its own) | none | none | Not needed | n/a | n/a |
| Customer | `home/home_shell` | Navigation shell | none | none | Not needed | n/a | n/a |
| Customer | `home/home_tab` | Services and active visit | GET /catalog/categories, /catalog/extras, /bookings | service_categories, extra_services, bookings | Complete | Automated + live | Waiting for frontend |
| Customer | `services/search_screen` | Search services | catalog GETs (device filter) | service_categories | Complete | Automated + live | Waiting for frontend |
| Customer | `services/explore_screen` | All services and tasks | GET /catalog/categories, /extras, /tasks | service_categories, extra_services, task_groups | Complete | Automated + live | Waiting for frontend |
| Customer | `services/service_detail_screen` | Details and reviews | GET /catalog/categories/{slug} | service_categories | Partial: written reviews not collected by the app, so empty | Automated + live | Waiting for frontend |
| Customer | `booking/inclusions_sheet` | Included and excluded | GET /catalog/tasks | task_groups | Complete | Automated + live | Waiting for frontend |
| Customer | `booking/book_sheet` | Choose booking type | none | none | Not needed | n/a | n/a |
| Customer | `booking/schedule_screen` | Days, slots, surcharge | GET /booking/availability | booking_options | Complete | Automated + live | Waiting for frontend |
| Customer | `booking/instant_screen` | Online helpers | GET /booking/instant/availability | experts, bookings | Partial: ETA fixed, map positions decorative (no maps provider) | Automated + live | Waiting for frontend |
| Customer | `booking/checkout_screen` | Create booking, server bill | POST /bookings | bookings, addresses, idempotency_keys | Complete; offers not applied (D1) | Automated + live | Waiting for frontend |
| Customer | `booking/payment_options_screen` | Wallet or UPI | POST /bookings/{id}/pay | payments, wallets, wallet_entries | Wallet complete; UPI sandbox only | Automated + live | Waiting for frontend |
| Customer | `booking/payment_status_screen` | Result and retry | GET /payments/{id}; webhook | payments, payment_events | UPI needs a gateway | Automated + live | Waiting for frontend |
| Customer | `booking/bookings_tab` | History | GET /bookings | bookings | Complete | Automated + live | Waiting for frontend |
| Customer | `booking/booking_detail_screen` | Live status, codes, expert | GET /bookings/{id} | bookings, booking_status_history | Complete | Automated + live | Waiting for frontend |
| Customer | `booking/booking_sheets` | Cancel with fee rules | POST /bookings/{id}/cancel; GET /refunds | bookings, refunds | Complete; reschedule API built, app shows "coming soon" | Automated + live | Waiting for frontend |
| Customer | `booking/extend_sheet` | Extend visit | GET /booking/extend-options; POST /bookings/{id}/extend | booking_options, payments | Complete | Automated + live | Waiting for frontend |
| Customer | `booking/rating_sheet` | Rate, extra star, favourite | POST /bookings/{id}/rating; PUT .../favourite | booking_ratings, favourite_experts, coin_entries | Complete | Automated + live | Waiting for frontend |
| Customer | `account/experts_screen` | Visited experts | GET /customers/me/experts | bookings, favourite_experts | Complete | Automated + live | Waiting for frontend |
| Customer | `account/favourites_screen` | Favourites | PUT /customers/me/experts/{id}/favourite | favourite_experts | Complete | Automated + live | Waiting for frontend |
| Customer | `account/account_tab` | Profile summary | GET /users/me, /users/me/addresses | users, addresses | Complete | Automated + live | Waiting for frontend |
| Customer | `account/edit_profile_sheet` | Edit profile | PATCH /users/me | users | Complete | Automated + live | Waiting for frontend |
| Customer | `account/saved_addresses_sheet` | Address book | /users/me/addresses (5 operations) | addresses | Complete | Automated + live | Waiting for frontend |
| Customer | `account/wallet_screen` | Balance, history, top-up | GET /wallet; POST /wallet/topups | wallets, wallet_entries, payments | Complete in sandbox; real top-up needs a gateway | Automated + live | Waiting for frontend |
| Customer | `account/offers_tab` | Offers and invite | GET /offers | offers | Partial: no discount applied (D1), no customer referral (D2) | Automated + live | Waiting for frontend |
| Customer | `account/help_screen` | FAQ, visits, refunds | GET /support/faq, /refunds | faqs, refunds | Complete | Automated + live | Waiting for frontend |
| Customer | `account/support_chat_screen` | Chat | GET/POST /support/messages | support_messages | Complete | Automated + live | Waiting for frontend |
| Customer | `account/manage_account_screen` | Log out, policies, data | POST /auth/logout | refresh_tokens | Logout complete; terms, privacy, manage data are coming soon | Automated + live | Waiting for frontend |
| Worker | `auth/splash_screen` | Restore session | GET /experts/me | experts, users | Complete | Automated + live | Waiting for frontend |
| Worker | `auth/login_screen` | Registered check | POST /auth/worker/check-phone | experts | Complete | Live | Waiting for frontend |
| Worker | `auth/otp_screen` | Verify OTP | POST /auth/send-otp, /auth/worker/verify-otp | experts, otp_challenges | Complete; real SMS needs a provider | Automated + live | Waiting for frontend |
| Worker | `onboarding/language_screen` | Language | PUT /experts/me/language | experts | Complete | Automated + live | Waiting for frontend |
| Worker | `onboarding/profile_setup_screen` | Name, area, skills | PUT /experts/me/profile | experts, expert_skills | Complete | Automated + live | Waiting for frontend |
| Worker | `onboarding/documents_screen` | KYC upload and review | POST /experts/me/documents/{type}; admin KYC | kyc_documents, stored_files | Complete; review is manual | Automated + live | Waiting for frontend |
| Worker | `home/home_shell` | Navigation shell | none | none | Not needed | n/a | n/a |
| Worker | `home/home_tab` | Online switch, today, location | PUT /experts/me/availability, /location; GET /today | experts, bookings | Complete | Automated + live | Waiting for frontend |
| Worker | `jobs/job_offer_sheet` | Receive, accept, decline | /experts/me/offers (3) | job_offers, bookings | Complete; polling, no push | Automated + live | Waiting for frontend |
| Worker | `jobs/job_screen` | Arrive, photos, code, tasks, finish | /experts/me/jobs (8) | bookings, stored_files, earning_entries | Complete; calls, chat, navigation not built (D4) | Automated + live | Waiting for frontend |
| Worker | `jobs/job_done_view` | Rate customer | POST .../customer-rating | customer_ratings | Complete | Automated + live | Waiting for frontend |
| Worker | `earnings/earnings_tab` | Month and week | GET /experts/me/earnings | earning_entries | Complete | Automated + live | Waiting for frontend |
| Worker | `earnings/payouts_screen` | Payout history | GET /experts/me/payouts | payouts | Complete; transfers are manual | Automated + live | Waiting for frontend |
| Worker | `earnings/early_payout_screen` | Early payout | POST /experts/me/payouts/early | payouts, earning_entries | Request complete; money transfer manual | Automated + live | Waiting for frontend |
| Worker | `earnings/bank_screen` | Payout account | PUT /experts/me/payout-account | payout_accounts | Complete; account not verified with a bank | Automated + live | Waiting for frontend |
| Worker | `earnings/rate_card_screen` | Rates and level | GET /experts/me/rate-card | coin_entries | Complete | Automated + live | Waiting for frontend |
| Worker | `profile/profile_tab` | Profile and logout | GET /experts/me; POST /auth/logout | experts | Complete | Automated + live | Waiting for frontend |
| Worker | `profile/performance_screen` | Ratings | GET /experts/me/ratings | booking_ratings | Partial: "customers loved" tags are not collected | Automated + live | Waiting for frontend |
| Worker | `rewards/coins_screen` | Coin history | GET /experts/me/coins | coin_entries | Complete; earning rules to confirm (D5) | Automated + live | Waiting for frontend |
| Worker | `rewards/level_screen` | Level progress | GET /experts/me/coins, /rate-card | coin_entries | Complete | Automated + live | Waiting for frontend |
| Worker | `shifts/attendance_screen` | Tomorrow and history | GET /experts/me/shifts; PUT attendance | attendance | Complete | Automated + live | Waiting for frontend |
| Worker | `shifts/leave_screen` | Apply leave | POST /experts/me/leaves; admin decision | leaves | Complete | Automated + live | Waiting for frontend |
| Worker | `shifts/overtime_screen` | Take or drop shifts | /experts/me/overtime (3) | overtime_slots, overtime_claims | Complete | Automated + live | Waiting for frontend |
| Worker | `shifts/emergency_screen` | Emergency logout | POST /experts/me/emergency-logout | safety_events, bookings | Complete | Automated + live | Waiting for frontend |
| Worker | `support/sos_sheet` | SOS alert | POST /experts/me/sos; admin queue | safety_events | Recorded; nobody is paged automatically | Automated + live | Waiting for frontend |
| Worker | `support/help_screen` | Call, chat, SOS | SOS only | safety_events | Partial: call is a phone link, chat not built (D4) | n/a | Waiting for frontend |
| Worker | `support/training_screen` | Courses | GET/POST courses | courses, course_progress | Complete | Automated + live | Waiting for frontend |
| Worker | `shop/shop_screen` | Shop orders | GET /experts/me/shop; POST orders | shop_items, shop_orders | Complete; fulfilment is manual | Automated + live | Waiting for frontend |
| Worker | `refer/refer_tab` | Referrals | GET/POST /experts/me/referrals | expert_referrals | Recorded; invite SMS needs a provider; reward added by operations | Automated + live | Waiting for frontend |
| Worker | `benefits/insurance_screen` | Policies and nominee | GET insurance; PUT nominee | insurance_policies, nominees | Complete; policies entered by operations | Automated + live | Waiting for frontend |
| Worker | `benefits/hospitals_screen` | Hospital search | GET /experts/hospitals | hospitals | Complete; real data needed, directions need maps | Automated + live | Waiting for frontend |
| Worker | `updates/updates_tab` | Updates and stories | GET /experts/me/updates | announcements, stories | Complete | Automated + live | Waiting for frontend |
| Admin | `DashboardPage` | "Dashboard coming soon" placeholder | none for the screen; 83 admin operations provided (see the [admin integration guide](admin-integration-guide.md)) | audit_log and the above | No screen to support yet | Automated + live | n/a |

## Remaining third-party requirements

| Need | For | State |
|---|---|---|
| SMS provider and DLT templates | sign-in, referral invites | HTTP relay adapter ready; no vendor chosen |
| Payment gateway | UPI payments, top-up, refunds to source | interface and signed webhook ready; sandbox only |
| Payout rail or manual process | expert payouts | recorded; manual |
| Maps / routing | real ETA, directions | fixed ETA, straight-line distance |
| Push notifications | job offers, visit status | history and outbox built; delivery simulated; apps poll |
| Telephony | masked calls | simulated; chat is built (REST and WebSocket) |
| Object storage | multi-server uploads | encrypted local disk |

## Known limitations

- Decisions D1 to D5 in the [integration guide](frontend-integration-guide.md#5-decisions-needed-from-the-product-owners).
- App lists and the older admin lists are capped (about 100 rows); the lists under `/api/v1/admin/records` are paginated.
- Data export and account deletion exist as APIs only ("Manage data" is coming soon in the apps).
- Uploads replaced by a newer file stay on disk; no retention job yet.
- New modules use parameterised SQL through a small helper, while the older auth and catalog modules use JPA.

## Production readiness

**Not production ready.** Real users need SMS and payment
providers, a payout process, the open decisions, and a deployment with the checks above run on it.
