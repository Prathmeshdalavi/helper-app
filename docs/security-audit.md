# Security review (self-review, not an independent audit)

**Run:** automated tests, and a dependency check against the public OSV database
(`scripts/dependency-scan.mjs`, last run 10 December 2026).
**Not run:** static analysis tool, penetration test, review by another person.

## In place and covered by tests
- Identity and role come only from the signed token; ownership checked per record (strangers get 404).
- **Blocking, suspension and deletion act on the next request**, including open chat sockets.
- OTP hashed, expiring, attempt-limited, locked out, rate-limited by phone and IP; not in responses.
- Refresh tokens hashed, single use, 7 days.
- Admin: Argon2id, TOTP with replay protection, 5-failure lock, 15 minute idle timeout, per-role areas, HttpOnly SameSite=Strict refresh cookie.
- Money: idempotency keys, row locks, unique indexes against double charge, double tip and double payout, append-only balanced ledger and receipts, maker-checker. Coupon discounts are computed by the server.
- Webhook HMAC and replay protection (project format, not any gateway's).
- **Encrypted at rest (AES-256-GCM):** uploaded files, bank/UPI details, TOTP secrets, emergency contacts,
  references, nominee name, date of birth, queued invite numbers, no-show evidence details.
- **Key rotation:** new values carry their key id; older keys only read; one call re-encrypts everything.
- **No default profile.** Production and staging refuse to start with development or example secrets,
  simulated providers, phone admin sign-in, an insecure cookie, Swagger, wildcard CORS, or together with
  `dev`/`test`.
- Personal data export, and account deletion that needs a fresh OTP and is refused while money, a visit or a
  case is open.
- Push, invite and OTP messages are sent outside database transactions.
- Shared-visit links: 192-bit random token, only its hash stored, sent in a POST body so it is not logged, expires, revocable, rate-limited; shows no address or phone number.

## Admin APIs (V15)
- **Fixed:** the admin session and role filter compared the raw request address, so an encoded address such as
  `/api/v1/%61dmin/...` skipped both checks for any admin token, also a revoked one that had not expired.
  Present up to commit 468104f. It now uses the decoded path; a test covers it.
- Seven roles, rate limits, masked phone numbers and emails in lists, audited exports with formula protection.
- The audit log rejects updates and deletes (the database owner can still bypass this).
- Single-person actions remain: coupons, zones, complaint refunds. A super administrator could create a second
  login and approve their own change once the 24 hour hold has passed.

Step 6 added a test of every admin address against all seven roles, no token, customer and worker; expired,
forged and ended sessions; the second factor and lock-out; SQL injection on the lists; bad request bodies;
and one customer or worker trying another's records. See
[step6-verification](../backend/docs/step6-verification.md).

## Step 10 audit
Attack scripts, races, a large-data performance run and a load run, with two fixes: a cap on request
body size (large bodies could run the backend out of memory) and no Android auto-backup of sign-in data.
See [step10-audit](step10-audit.md).

## Dependency check
| Where | Result |
|---|---|
| Backend, shipped (125 packages) | **0 advisories** after upgrading Bouncy Castle 1.81 to 1.85 (it had 5, two rated critical) |
| Backend, build and test only (45) | 0 |
| Customer app (104), Worker app (90) | 0 |
| Admin web (406) | 0. The advisories found on 8 December (`react-router` 6, `vite` 5, `esbuild` 0.21) went with the upgrade to `react-router` 7 and `vite` 6 |

A clean result means no published advisory on that date, nothing more. CI is set to repeat the backend check.

## Open risks
| Risk | Action |
|---|---|
| A suspended expert cannot raise an SOS (unchanged behaviour), also if suspended during a visit | Decide (see decision table) |
| Not column-encrypted: names, phone numbers and emails in `users`, addresses, chat text, locations, referral names and numbers, complaint and support text | Protect the database and backups; decide whether any need it |
| Losing `DATA_ENCRYPTION_KEY` loses the encrypted data | Back it up apart from the database |
| Retention periods are not decided, so retained records are never purged | Legal decision |
| Uploads that were replaced, or belong to a deleted account, stay on disk | Retention job after the decision |
| Spent OTP rows keep the phone number for up to a day after account deletion | The daily cleanup removes them |
| Outbox delivery is at least once: a crash can repeat a message | Accepted |
| Payment, refund and masked-call provider calls still run inside database transactions (all simulated today) | Rework when a real provider's contract is known |
| Dev prints OTPs to the log and uses 4 digits; dev and test allow admin sign-in by listed phone | Local machines only; both options refused in prod |
| Completion code is optional (the Worker App never sends it) | Make mandatory once the app sends it |
| Anyone can report a no-show once the waiting time passes. A server snapshot is now kept, but it shows location only if the app sends it | Review incidents; decide whether evidence is required |
| The app database user in local setups owns the schema | Use `database/roles.sql` for shared environments |
| Uploads are on one server's disk | Object storage adapter before running two servers |
| Export, deletion, evidence, incidents, chat and ledger have APIs but no screens | With the apps and admin dashboard |

## Load check (`scripts/load-test.mjs`)
Local, read-only, 100 concurrent callers, 2,000 requests per endpoint, one customer with little data, on the
V13 backend (which now checks the account on every request). No request failed; p95 was 80 to 228 ms on the
first run and 61 to 138 ms on the second, under the 500 ms target. An earlier first run on V12 had exceeded
it (1112 ms), so start-up behaviour varies. Writes, large data sets, admin traffic and a deployed
environment were not measured, so the target is not proven.
