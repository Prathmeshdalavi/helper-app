# Step 10: security, performance and readiness audit (provider-independent part)

**Date:** 10 December 2026. **Branch:** `security/step10-audit`, from the verified Step 8 commit `e05279a`.
**Kind:** self-review with attack scripts and load runs on a local throwaway backend. It is not an independent
penetration test, and nothing here ran against a deployed environment.
**Data:** throwaway test databases on a separate local PostgreSQL cluster. The original `helper_app`
database was not touched. Every provider (SMS, payments, push, calls, payouts) was simulated.

## What was checked

### Access and input (`scripts/audit/probe.mjs`, 57 checks, all refused)
- **Another customer:** 16 booking actions on someone else's booking.
- **Another worker:** 8 job actions on someone else's job.
- **Other people's records:** addresses, emergency contacts, payments, sandbox completion.
- **Wrong role:** customer → worker and admin APIs, worker → customer and admin APIs, and no token at all.
- **Forged tokens:**
  - with the roles claim changed;
  - unsigned (`alg: none`);
  - signed with a guessed HMAC key.
- **Sign-in tokens and codes:**
  - refresh-token rotation, and reuse detection that also ends the newer token;
  - the OTP lock-out after wrong guesses.
- **Mass assignment:**
  - role, id and phone in a profile update;
  - client-sent prices and discounts on a booking (the server stored its own ₹168.25, discount 0);
  - negative, huge and fractional amounts.
- **Uploads:**
  - a script named `.png`;
  - a 7 MB file;
  - a path in the file name.
- **Bad input:**
  - malformed JSON and bad ids (no internals in errors);
  - SQL in admin search and sort;
  - an over-long chat message;
  - script in a name.
- **Public endpoints:**
  - the payment webhook without a signature, and with a wrong one;
  - a shared-visit link with a made-up token.
- **Response headers:** API responses send `nosniff` and no-cache headers.

### Reviewed in code, no change needed
| Area | Finding |
|---|---|
| **Role table** | `SecurityRules` (one table of who may call what). `AdminSecurityMatrixTest` walks every admin address, so a new endpoint cannot be left open. |
| **Record ownership** | Every booking, job, chat, safety and visit action filters by the caller (`customer_id = ?` / `expert_id = ?`). |
| **SQL injection** | Admin lists sort and filter only by whitelisted columns; all values are bound. |
| **CSV export** | Neutralises spreadsheet formulas. |
| **Uploads** | Checked by their content (JPEG/PNG magic bytes), size-capped, encrypted at rest. |
| **Payment webhook** | HMAC with constant-time comparison, freshness window, amount match, single processing. The sandbox completion endpoint answers 404 unless the sandbox provider is on. |
| **Client IP for rate limits** | Taken from the connection (`forward-headers-strategy=native` in prod), so a client cannot fake it with a header. |
| **Prod configuration** | `StartupSafety` refuses to start with: dev secrets, simulated providers, insecure cookie, Swagger, or wildcard CORS. The admin refresh cookie is HttpOnly, Secure and SameSite=Strict. |
| **Logs** | No tokens, phone numbers or bodies in the 96,791-line backend log of these runs. Only the dev OTP lines, which prod refuses. |
| **Several servers** | Scheduled jobs use `FOR UPDATE SKIP LOCKED`. The rate limiter is in PostgreSQL, so limits hold across servers. |
| **Admin dashboard** | Strict CSP, `X-Frame-Options: DENY`, `nosniff`, `no-referrer`. Tokens are kept in memory; only the idle timer uses `localStorage`. No `dangerouslySetInnerHTML`. |
| **Mobile apps** | Tokens in `flutter_secure_storage`, not SharedPreferences or logs. No logging interceptor. Cleartext HTTP is allowed only in the debug manifest. |

### Data integrity and concurrency (`scripts/audit/race.mjs`, 5 of 5)
- **One booking paid 20 times at once:** charged once. The other 19 calls got 409.
- **Five bookings paid at once from a wallet that covers one:** one paid, and the balance never went negative.
- **A coupon limited to 3 uses, tried by 10 customers at once:** used exactly 3 times.
- **A once-per-person coupon, tried 10 times at once by one customer:** used once.
- **Afterwards:** every ledger journal still balances.
- **In code:** coupon, wallet, early payout and shop order spending all lock their row (`FOR UPDATE`) before checking the limit.
- **Database:** every money column (`*_paise`) has a CHECK constraint, except `shop_orders.price_paise`. That column is copied from the catalogue price, never from a request.

### Performance (`scripts/audit/bulk.sql`, `perf.mjs`, `scripts/load-test.mjs`-style run)
- **Data:** 300,000 bookings and 20,000 extra customers. One customer has 3,000 bookings and one worker has 3,000 jobs.
- **Sequential reads:**
  - p50 per endpoint was 15–53 ms for customer and worker screens, and 15–128 ms for admin lists and the dashboard;
  - the slowest were the admin dashboard (128 ms) and the customer list sorted by booking count (116 ms).
- **Load:** 50 parallel clients for 30 s over mixed customer reads:
  - 95,940 requests (about 3,200/s);
  - p50 12 ms, p95 36 ms, p99 51 ms;
  - every reply 200, and no error in the backend log.
- **Indexes:**
  - the hot paths are indexed: dispatch, offers, ledger, wallet, payments, admin lists and the block checks (covered by primary keys);
  - 37 foreign keys have no index of their own. All of them sit on small tables, or are read only by privacy export or deletion, so none was added.

## Issues found and fixed

### 1. Large request bodies could run the backend out of memory (high)
- **What:** any JSON body was read whole into memory, with no size limit, on public endpoints too.
- **Effect:** twenty 60 MB bodies sent at once to `POST /auth/check-phone` caused `OutOfMemoryError: Java heap space`.
  - 12 requests failed with 500 and 7 connections dropped.
  - No sign-in was needed.
- **Fix:** `BodySizeFilter` caps every non-upload body at 1 MB (`platform.http.max-body-bytes`). File uploads keep their own multipart limits.
  - A declared size over the cap gets 413 before anything is read.
  - A body without a declared size stops being read at the cap.
- **Test:** `BodySizeIntegrationTest`, on a real server.
  - Without the fix, 2 of its 4 tests fail. With it, all 4 pass.
  - It also checks that a 2 MB photo upload still works.
- **Reverse proxy:** a proxy in front, such as nginx with its default 1 MB, would also stop this. The backend no longer depends on that.

### 2. Android auto-backup copied sign-in data that cannot be restored (medium, both apps)
- **What:** both apps left Android auto-backup on. `flutter_secure_storage` seals tokens with a key that never leaves the phone.
- **Effect:** a backup restored to a new phone holds data that cannot be read, and the library's documentation names the resulting error, "Failed to unwrap key".
- **Fix:** `android:allowBackup="false"` in both main manifests, as the library's documentation asks.
- **Checked in the built apps:** both release APKs were rebuilt, and `aapt2 dump xmltree` shows `allowBackup=false` in each. The Step 8 APKs did not set it, so it defaulted to on.
  - Worker: 53.7 MB. Customer: 55.6 MB.
  - Copies with checksums are in `D:\Helper_App_evidence\apk-step10`.

### 3. Review follow-ups to the body cap (low)
- **Server language:** upload detection lowercased the content type in the server's language. In Turkish,
  `MULTIPART` becomes `multıpart`, so an upload over 1 MB would have been refused. It now uses
  `Locale.ROOT`.
- **CORS on the refusal:** the 413 is sent before the security chain, which is where CORS headers are added,
  so a browser on an allowed origin could not read it.
  - It now adds the same headers from the same CORS configuration. An origin that is not allowed still gets
    none; the policy is unchanged.
  - Tests: `BodySizeFilterTest` (4) and one more case in `BodySizeIntegrationTest`. Three of them fail
    without the change.

### 4. OTP resend refused although the cooldown was zero (low, existed before)
- **What:** PostgreSQL keeps microseconds and rounds. On Windows the clock moves in ticks, so a code saved
  in the same tick could read back 0.5 µs "after" the next request. The negative gap counted as "too soon".
- **Effect:**
  - With the production cooldown (60 s) this changes nothing.
  - With a cooldown of 0, as in the test profile, it refused the request.
  - It made `AuthFlowIntegrationTest` fail in the full suite. A diagnostic run showed
    `last=…25.299495Z now=…25.2994945Z`.
- **Fix:** a negative gap now counts as zero.
- **Test:** `OtpServiceTest` has a new case, which fails without the fix.

### 5. A wrong encryption key was not noticed at start-up (medium)
- **Found by:** the backup drill.
- **What:** with a different `DATA_ENCRYPTION_KEY`, the backend started and reported healthy.
  - Every encrypted file and field then failed.
  - `EncryptionMaintenance` would have sealed new values with the wrong key next to the old ones.
- **Fix:** `EncryptionKeyCheck` refuses to start when any key id found in the data is not configured, or when no
  configured key opens a sample.
  - It runs before the server takes requests and before `EncryptionMaintenance`.
  - A missing stored file only warns. Messages name the table and key id, never a value or a key.
- **Tests:**
  - `EncryptionKeyCheckTest` (7) covers the right key, a wrong key, a previous key, a missing file, a damaged
    value, data from before key ids, and an empty database.
  - `EncryptionKeyCheckIntegrationTest` runs its SQL on the real schema.
  - The drill confirmed it on a restored copy.

### 6. Backups were readable, unchecked, and the rehearsal left a copy in %TEMP% (medium)
- **Found by:** the backup drill.
- **Fix:**
  - Backups are now encrypted with GnuPG and have checksums and a manifest.
  - Each backup is read back when written. `db-backup-verify.ps1` repeats that check later.
  - The restore checks everything before it creates anything.
  - The rehearsal works in `-WorkDir` and removes its copy of the data.
- **Details and results:** [backup-restore-drill.md](backup-restore-drill.md), second run.

## After the fixes
- **Backend tests:**
  - 253 run, 0 failures;
  - after issues 3 and 4: 259 run, 0 failures;
  - after issues 5 and 6: **267 run, 0 failures, 0 skipped**. `AppCatalogueConsistencyTest`, skipped before because it needs the customer app's service list next to the build copy, now runs and passes.
- **Rebuilt backend, the same runs again:**
  - `probe.mjs`: 57 of 57 refused;
  - `race.mjs`: 5 of 5.
- **Twenty 60 MB bodies at once:** all 20 answered 413 without being read. No out-of-memory error, and the server kept answering.
- **Load:** 87,923 requests in 30 s, all 200, with p95 39 ms and p99 71 ms.
- **Dependency check against OSV:**
  - backend: 125 shipped and 45 build-only packages, 0 advisories;
  - customer app: 104 packages, 0 advisories;
  - worker app: 90 packages, 0 advisories;
  - admin web: 406 packages, 0 advisories.
- **Not re-run:**
  - Flutter tests and admin-web tests: no Dart or TypeScript code changed;
  - the APK build: it waited for the user's go-ahead because Gradle writes to C:; it was then run (see issue 2).

## Open: needs the user's decision, an account, or a deployment
| Item | Why it is open |
|---|---|
| **Release signing** | Both release builds are signed with the debug key (`signingConfigs.getByName("debug")`). An upload keystore and Play Console account are needed. |
| **Production API addresses** | `env/prod.json` and `env/staging.json` hold `api.example.com` placeholders. They need the real domain and TLS. |
| **HSTS and TLS** | Set at the TLS terminator in front of the backend and the admin dashboard. Not testable locally. |
| **Third-party providers** | SMS (OTP), payment gateway (UPI, refunds, webhook format), push, masked calls, WhatsApp and payouts all run simulated. `StartupSafety` refuses them in prod, so the server will not start until each is configured. |
| **Object storage** | Uploads are on one server's disk (`LocalBlobStore`). Running two servers needs an object-store adapter. |
| **Backups and monitoring** | Encrypted, checked backups and the start-up key check passed a local drill ([backup-restore-drill](backup-restore-drill.md)). A schedule, off-site copies, a secret manager for the passphrase and key, and alerting depend on the hosting. |
| **Rate limits on ordinary reads** | They are not rate-limited per user (sign-in, OTP, chat, sharing and export are). A proxy or WAF limit is advised. |
| **Independent penetration test** | Not done. This is a self-review. |
| **Earlier open risks** | Those in [security-audit.md](security-audit.md) are unchanged. |
