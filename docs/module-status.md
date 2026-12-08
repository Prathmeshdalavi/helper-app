# Module status

Local results (JDK 17, PostgreSQL 18, Windows): **120 backend tests, 0 failures**; 11 migrations applied
to an empty database and V11 applied over a V10 database with data; 143 API operations; customer app
tests pass against this backend (61); worker app tests pass except that its two live files cannot run
back to back, because both request an OTP for the same admin number within the 60 s cooldown (each
passes on its own). 416 frontend and shared files have identical checksums before and after.

Screen-by-screen mapping of the apps to APIs: [coverage report](../backend/docs/coverage-report.md)
(its totals and "waiting for frontend" column predate the app integration and this change).
Schema: [ERD](../database/docs/erd.md). API: `backend/docs/openapi.json` and the Postman collection.

| Module | Classification |
|---|---|
| Customer and worker OTP sign-in, tokens | Implemented and locally tested; SMS simulated |
| Admin email, password, TOTP, roles, idle timeout | Implemented and locally tested; awaiting dashboard |
| Profiles, addresses, catalogue, schedule | Implemented and locally tested |
| Bookings, broadcast offers, job lifecycle | Implemented and locally tested |
| Manual assignment and ranking | Implemented and locally tested; travel time simulated |
| Payments, wallet, refunds | Implemented using development simulation |
| Earnings, payouts, maker-checker, ledger | Implemented and locally tested; money transfer manual |
| KYC and bank verification | Manual review; prepared for a provider |
| Notifications and outbox | Delivery simulated; awaiting frontend |
| Chat | Implemented and locally tested; awaiting frontend |
| Masked calling | Simulation; awaiting provider and frontend |
| Contacts, blocking, complaints, consent | Implemented and locally tested; awaiting frontend |
| Zones, waitlist, radius | Implemented; zone data needed |
| Location history | Implemented; apps send no location |
| Travel charges, multi-service pricing, cancellation amounts | Blocked by unresolved requirements |
| Remaining items | See "Not built yet" in [business rules](business-rules.md) |

## Differences from the requested stack

| Asked | Used | Why |
|---|---|---|
| JDK 21 | JDK 17 | 21 is not installed |
| PostgreSQL 17 | 18 locally, 16 in compose | 17 is not installed |
| PostGIS and GiST indexes | distance computed in SQL and Java | extension not installed |
| Testcontainers, Docker | real local PostgreSQL | Docker was not running; image and compose unverified |

**Not production ready.** No real provider is integrated, nothing is deployed, and the items above are open.
