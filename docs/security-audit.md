# Security review (self-review, not an independent audit)

**Not run:** dependency vulnerability scanner, static analysis tool, penetration test.

## In place and covered by tests
- Identity and role come only from the signed token; ownership checked per record (strangers get 404).
- OTP hashed, expiring, attempt-limited, locked out, rate-limited by phone and IP; not in responses.
- Refresh tokens hashed, single use, 7 days.
- Admin: Argon2id, TOTP with replay protection, 5-failure lock, 15 minute idle timeout, per-role areas, HttpOnly SameSite=Strict refresh cookie.
- Money: idempotency keys, row locks, unique indexes against double charge, double tip and double payout, append-only balanced ledger and receipts, maker-checker. Coupon discounts are computed by the server.
- Webhook HMAC and replay protection (project format).
- KYC files and bank details encrypted (AES-GCM).
- Shared-visit links: 192-bit random token, only its hash stored, sent in a POST body so it is not logged, expires, revocable, rate-limited; shows no address or phone number.
- Simulated SMS, payments and providers refuse to start in prod; staging uses prod rules.

## Open risks
| Risk | Action |
|---|---|
| The default profile is `dev`. A server started without `SPRING_PROFILES_ACTIVE=prod` runs with simulations and public dev secrets | Set the profile in every deployment; consider removing the default before deploying |
| Dev prints OTPs to the log and uses 4 digits | Local machines only |
| Dev and test allow admin sign-in by listed phone (`admin.phone-login`) | Off in prod |
| A blocked user's access token still reads for up to 15 minutes | Accept or add a revocation check |
| No tool to rotate `DATA_ENCRYPTION_KEY` | Build before real data; back the key up |
| Date of birth, references and emergency contacts are stored unencrypted | Decide before real data |
| Completion code is optional (the app may omit it) | Make mandatory once the app always sends it |
| Anyone can report a no-show once the waiting time passes; there is no location proof while apps send none | Review incidents; require location when available |
| The app database user in local setups owns the schema | Use `database/roles.sql` for shared environments |
| Replaced uploads stay on disk; no account export or deletion | Needed before launch (privacy law) |
| Incidents, onboarding, chat and ledger have APIs but no dashboard | With the admin dashboard |

## Load check (`scripts/load-test.mjs`)
Local, read-only, 100 concurrent callers, 2,000 requests per endpoint, one customer with little data, on
the V12 backend. No request failed. On the **first run just after start-up**, p95 was 1112 ms (catalogue)
and 607 ms (bookings), over the 500 ms target; two repeat runs on the warmed server gave 79 to 398 ms.
The laptop had about 1 GB of memory free. Writes, large data sets, admin traffic and a deployed
environment were not measured, so the target is not proven.
