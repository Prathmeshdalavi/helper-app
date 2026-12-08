# Module status

Local results (JDK 17, PostgreSQL 18, Windows): **127 backend tests, 0 failures**. Migrations V1 to V12
apply to an empty database; V11 to V12 over test databases with data; a V2 database with accounts upgraded
to V12 on a copy with no rows lost. 164 API operations; none of the earlier 143 were removed. Customer app
tests pass against this backend (61). Worker app tests pass
(38); its two live files must run on a database where their fixed overtime shift does not exist yet, and
more than 60 s apart (admin OTP limits). 416 frontend and shared files have identical
checksums before and after.

Screen mapping: [coverage report](../backend/docs/coverage-report.md). Schema: [ERD](../database/docs/erd.md).
API: `backend/docs/openapi.json` and the Postman collection. Rules: [business rules](business-rules.md).

| Module | Classification |
|---|---|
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
| Service areas | Implemented with provisional circles; apps send no coordinates |
| GST tax invoices, travel charges, multi-service pricing, fee beneficiaries | Blocked by unresolved requirements |

## Differences from the requested stack

| Asked | Used | Why |
|---|---|---|
| JDK 21 | JDK 17 | 21 is not installed |
| PostgreSQL 17 | 18 locally, 16 in compose | 17 is not installed |
| PostGIS and GiST indexes | distance computed in SQL and Java | extension not installed |
| Testcontainers, Docker | real local PostgreSQL | Docker was not running; image and compose unverified |

How to add them: [toolchain setup](toolchain-setup.md).

**Not production ready.** No real provider is integrated, nothing is deployed, and the decisions in the
[decision table](decision-table.md) are open.
