# Step 6: database and configuration testing

What was tested on top of commit `2f6a4ac`, what was found, and what is still open. Everything here was run
on one development machine with test databases; nothing was deployed and no real payment or payout was made.

## Defects found and fixed

| # | Defect | Fix |
|---|---|---|
| 1 | A burst of about 10 or more simultaneous bookings (or other rate-limited requests inside a transaction) used up the connection pool; requests failed with `500` for several seconds | The rate limiter has its own pool (3 connections by default) |
| 2 | A provider repeating a late callback could refund twice at the gateway | The refund row is claimed before money moves |
| 3 | The ledger missed wallet bonuses, complaint refunds, manual incentives, cash collected and product costs | Journalled from now on. Earlier gaps are not back-filled |
| 4 | An operator cancelling a running visit kept the money for paid extra time | Refunded |
| 5 | A complaint refund on an active booking could be paid again by a later cancellation | Only after the visit is completed or cancelled |
| 6 | Admin earnings and payouts could be created twice by a double click | `Idempotency-Key` is required |
| 7 | Registration while paused answered `500` | Answers with the proper error |
| 8 | Offering work used only a zone's circle and ignored its drawn outline | Follows the outline |
| 9 | Out-of-range coordinates were accepted by the zone checks, and a self-crossing outline was accepted without PostGIS | Both refused |
| 10 | Missing foreign key, value checks, history protection and indexes | Migration V16 |
| 11 | With PostGIS installed, upgrading a database stopped at V11 to V13 failed | Spatial indexes are created only once the outline column exists |
| 12 | Hindi and Marathi printed as `?` in PDF exports | Embedded Noto Sans Devanagari (SIL OFL 1.1), shaped by the JDK |
| 13 | With `payout.refund-approval-limit-paise` set, a complaint refund above it failed with `500` (wrong column name) | Fixed; tested |
| 14 | A dashboard on another origin could not read a download's file name or its `X-Truncated` flag | Both headers are exposed |

An earlier fix in this step also booked kept cancellation and no-show fees as platform revenue. Who receives
them is not decided, so that was withdrawn: they stay in `CUSTOMER_FUNDS` ([open decisions](open-decisions.md)).

## Database (V16)

V16 only adds: one foreign key, value checks, triggers that stop money history being changed or removed, six
indexes and the function `zone_outline_covers`. A fresh install and an upgrade from every earlier version give
the same schema (`MigrationUpgradeTest`). Upgrading a copy with 100,000 bookings left row counts and money
totals identical; backup and restore into a new database gave the same totals.

## Configuration

149 settings: 73 `FULL`, 70 `PARTIAL` (36 of them message templates), 6 `FUTURE`. Every setting is checked for
its default, bad values, allowed scopes, approval rule, scheduling and rollback. All 143 that the backend reads
also have a test that changes them and sees the behaviour change, and the build fails if a new setting has
none. The table with the status, limitation and test of each is in
[business configuration](business-configuration.md#settings). `PARTIAL` mostly means an app or a real provider
is still missing.

## PDF export

A generated sample was checked by eye (reph, vowel signs, conjuncts, `ऱ्हाणे`, Devanagari digits, mixed
English) and its extracted text matched. CI builds such a PDF inside the production image. Wording of the
message templates has not been reviewed by a native speaker.

## Load (local only, not a capacity claim)

One backend (`-Xmx768m`), PostgreSQL 18 on the same 12-thread, 8 GB machine, 22,002 users, 100,000 bookings.
70 customers, 30 workers and 10 admin loops, booking, paying, offering, accepting, cancelling and reading
admin lists and reports.

| Run | Requests | Requests/s | p50 | p95 | p99 | Errors |
|---|---|---|---|---|---|---|
| About 1 s between actions, 120 s | 20,049 | 159 | 9 ms | 28 ms | 159 ms | 0 |
| No pause, 60 s | 66,951 | 1,113 | 71 ms | 133 ms | 207 ms | 0 |

Slowest was the reconciliation report (p95 260 ms and 487 ms). Peak server memory 564 MB. Before fix 1 the
second run had 2,000 errors (booking rate limits and pool exhaustion). Afterwards: no worker with two live
visits, no unbalanced journal, no double charge, no deadlock.

Repeated after the later fixes: 47,520 requests with no pause, p95 228 ms, no errors, and again no unbalanced
journal, double charge, over-refund or expert with two live visits. Connection sizing for several instances is
in [deployment and operations](deployment-and-operations.md).

## Failure and recovery

Two backends on one database: a setting approved on one was served by the other at once. With the database
cut off, requests answered `500` without internal detail (up to 5 s), readiness turned `503`, and service
returned within a second of the database coming back, without a restart. A backend killed with 40 bookings in
flight: retrying with the same keys on the other gave exactly one booking and one payment each. A failing push
provider does not affect bookings; a refund that times out leaves the visit unchanged.

## Tests and continuous integration

**Status: Step 6 verified on 2026-12-08** (the open items below stay open).

235 tests, none failed or skipped, locally on Java 17 and 21. CI for commit `66df7bc`
([run](https://github.com/Prathmeshdalavi/helper-app/actions/runs/48050633050)) passed all three jobs, each
with 235 of 235: Java 17 with PostgreSQL 16.16, Java 21 with PostgreSQL 17.12, and Java 21 with PostgreSQL 17.5
and PostGIS 3.5.2. Each job also started the production image, applied 16 of 16 migrations (77 tables, same
schema), restarted it, refused a development secret and built a Devanagari PDF inside it.

Two earlier runs failed in the PostGIS job. Commit `fdec3de` failed one upgrade test (defect 11). Commit
`a46d905` passed its tests but failed once while building the production image; the log was not readable, the
cause is unknown, and it did not recur. A failed image build now shows its error on the run page.

## Admin Dashboard readiness

The backend is ready for the dashboard to be built against it: sign-in with password and code, roles, lists
with filters and exports, configuration with approval, dashboard figures and money routes, described in the
[integration guide](admin-integration-guide.md). `admin-web` itself is still a placeholder, its
[dependencies](frontend-security-advisories.md) need upgrading, and payments, payouts, SMS, push and maps are
simulated. This is not production readiness.

## Open items

| Item | Needs |
|---|---|
| PostGIS and Docker are checked by CI only, not locally; Cloud SQL is untried | A deployment target |
| Frontend dependency advisories in `admin-web` | The frontend developer: [advisories](frontend-security-advisories.md) |
| Money, tax and ledger choices | [Open decisions](open-decisions.md) |
| A pending gateway refund is never completed or retried | The real provider's contract |
| Payouts can only draw on the current month's earnings; older unpaid amounts stay | Business rule |
| TDS is calculated but not journalled | Tax decision |
| Past ledger gaps (defect 3) are not back-filled | Decide before real money |
| A draft made before another approval can later overwrite it (the approver sees the current value) | Decide |
| A super admin can create a second login and approve with it after 24 hours | A second real person holding finance approval |
| Coupons, zone approval and complaint refunds need only one administrator | Business rule |
| Finance admins can open before and after photos of visits | Decide whether to restrict |
| Manual assignment does not apply the daily limit or the worker's zones | Business rule |
| When the database is down, errors use Spring's default body, not the usual envelope | Small change |
| `GET /api/v1/app/config` has no rate limit | Limit at the proxy |
| The availability screen shows global prices; the bill uses scoped prices | App change |
