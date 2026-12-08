# Module status

Local results (8 December 2026, PostgreSQL 18, Windows): **208 backend tests, 0 failures**, on JDK 17
and on JDK 21. Migrations V1 to V16 apply to an empty
database. On copies: a V12 database with readable personal data upgraded to V13 with every value encrypted
and no rows lost, and a V2 database with accounts upgraded to V13. A copy of a V13 database upgraded to V14 with row counts and money totals unchanged. A copy of a V14 database upgraded to V15 with no row lost and money totals unchanged. 204 API operations; none removed. Step 6 details: [step6-verification](../backend/docs/step6-verification.md).
Before Step 5, the Customer app tests (61) and Worker app tests (38) passed against this backend (not rerun since); the worker's two live files
need a fresh database and a gap of more than 60 s (admin OTP limits). Frontend code is unchanged; the only
file changed under `shared/` is the environment variable document. Service catalogue data is identical.

Screen mapping: [coverage report](../backend/docs/coverage-report.md). Schema: [ERD](../database/docs/erd.md).
API: `backend/docs/openapi.json` and the Postman collection. Rules: [business rules](business-rules.md).

| Module | Classification |
|---|---|
| Startup safety, access revocation, encryption and key rotation | Implemented and locally tested |
| Personal data export and account deletion | Implemented and locally tested; awaiting frontend; retention periods undecided |
| Message outbox (push, invite SMS, OTP after commit) | Implemented and locally tested; delivery simulated |
| No-show evidence | Mechanism ready; not required for any charge; awaiting frontend |
| Several servers | Jobs, limits and chat are safe; **file storage is still one disk** |
| Customer and worker OTP sign-in, tokens | Implemented and locally tested; SMS simulated |
| Admin email, password, TOTP, roles | Implemented and locally tested; awaiting dashboard |
| Profiles, addresses, catalogue, schedule | Implemented and locally tested |
| Bookings, offers, job lifecycle | Implemented and locally tested |
| Manual assignment and ranking | Implemented and locally tested; travel time simulated |
| Payments, wallet, refunds | Implemented using development simulation |
| Earnings, payouts, ledger | Implemented and locally tested; money transfer manual |
| Tips, receipts, coupons | Implemented and locally tested; awaiting frontend; no coupon configured |
| Reschedule and no-show | Implemented and locally tested; awaiting frontend |
| Worker onboarding checks | Implemented; full enforcement off until the app collects them |
| KYC, liveness and bank verification | Manual review; prepared for a provider |
| Notifications (English, Hindi, Marathi) | Delivery simulated; awaiting frontend; wording needs review |
| Chat, contacts, blocking, complaints, consent | Implemented and locally tested; awaiting frontend |
| Trusted sharing, check-ins, overdue alerts | Implemented and locally tested; awaiting frontend |
| Masked calling | Simulation; awaiting provider and frontend |
| Service areas | Implemented with provisional circles or drawn boundaries; apps send no coordinates; PostGIS path run in CI, not locally |
| Business configuration, versioning and approval | Implemented and locally tested, with admin APIs; of 149 settings 69 are fully functional, 59 partially, 21 stored only |
| Admin management APIs: dashboard, lists, exports, reports, accounts, pricing preview | Implemented and locally tested; awaiting dashboard; passed CI at 2f6a4ac (run 48031268945) |
| Pricing engine and booking terms snapshot | Implemented and locally tested; tax rates not approved |
| GST tax invoices, travel charges, multi-service pricing, fee beneficiaries | Blocked by unresolved requirements |

## Differences from the requested stack

| Asked | Used | Why |
|---|---|---|
| JDK 21 | built for 17; tests also pass on 21 | 21 used from Android Studio's bundled JDK, not installed |
| PostgreSQL 17 | 18 locally, 16 in compose by default | 17 is not installed; CI runs 16 and 17, compose is not run |
| PostGIS and GiST indexes | used when installed, otherwise Java | extension not installed locally; that path runs in CI |
| Testcontainers, Docker | real local PostgreSQL | Docker was not running; CI builds and runs the image, compose is not run |

How to add them: [toolchain setup](toolchain-setup.md).

**Not production ready.** No real provider is integrated, nothing is deployed, and the decisions in the
[decision table](decision-table.md) are open.
