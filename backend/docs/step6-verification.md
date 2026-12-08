# Step 6: database and configuration testing

What was tested on top of commit `2f6a4ac`, what was found, and what is still open. Everything here was run
on one development machine with test databases; nothing was deployed and no real payment or payout was made.

## Defects found and fixed

| # | Defect | Fix |
|---|---|---|
| 1 | A burst of about 10 or more simultaneous bookings (or other rate-limited requests inside a transaction) used up the connection pool; requests failed with `500` for several seconds | The rate limiter has its own 3-connection pool |
| 2 | A provider repeating a late callback could refund twice at the gateway | The refund row is claimed before money moves |
| 3 | The ledger missed cancellation fees, wallet bonuses, complaint refunds, manual incentives, cash collected and product costs | All are journalled from now on. Earlier gaps are not back-filled |
| 4 | An operator cancelling a running visit kept the money for paid extra time | Refunded |
| 5 | A complaint refund on an active booking could be paid again by a later cancellation | Only after the visit is completed or cancelled |
| 6 | Admin earnings and payouts could be created twice by a double click | `Idempotency-Key` is required |
| 7 | Registration while paused answered `500` | Answers with the proper error |
| 8 | Offering work used only a zone's circle and ignored its drawn outline | Follows the outline |
| 9 | Out-of-range coordinates were accepted by the zone checks, and a self-crossing outline was accepted without PostGIS | Both refused |
| 10 | Missing foreign key, value checks, history protection and indexes | Migration V16 |

## Database (V16)

V16 only adds: one foreign key, value checks, triggers that stop money history being changed or removed, six
indexes and the function `zone_outline_covers`. A fresh install and an upgrade from every earlier version give
the same schema (`MigrationUpgradeTest`). Upgrading a copy with 100,000 bookings left row counts and money
totals identical; backup and restore into a new database gave the same totals.

## Configuration

149 settings: 73 `FULL`, 70 `PARTIAL` (36 of them message templates), 6 `FUTURE`. Every setting was checked for
its default, bad values, allowed scopes, approval rule, scheduling and rollback. Behaviour is tested for the
main pricing, pay, booking, cancellation, wallet, payout, application and dashboard settings; **not every one
of the 149 has its own behaviour test**.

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

## Failure and recovery

Two backends on one database: a setting approved on one was served by the other at once. With the database
cut off, requests answered `500` without internal detail (up to 5 s), readiness turned `503`, and service
returned within a second of the database coming back, without a restart. A backend killed with 40 bookings in
flight: retrying with the same keys on the other gave exactly one booking and one payment each. A failing push
provider does not affect bookings; a refund that times out leaves the visit unchanged.

## Open items

| Item | Needs |
|---|---|
| PDF export shows Hindi and Marathi as `?` (CSV, Excel and the API keep them) | A bundled Devanagari font and a PDF library that shapes it |
| PostGIS queries and Docker start-up are not run locally | The CI jobs, after a push |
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
