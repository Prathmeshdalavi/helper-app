# Deployment and operations

Nothing has been deployed. This is the procedure once the items under "Before real users" are closed.

## Before real users (blockers)

1. **SMS:** choose a provider, register DLT templates, then set `SMS_PROVIDER=http` with `SMS_HTTP_URL` and
   `SMS_HTTP_TOKEN` pointing at a relay that accepts `{"to","message"}`, or write that provider's `SmsSender`.
   With `none`, nobody can sign in.
2. **Payments:** choose a gateway and implement `PaymentGateway` (create charge, refund) plus its webhook
   format. With `none`, UPI answers 503, so no new money can enter the wallet.
3. **Payouts:** early and weekly payouts are recorded as `processing`; a person (or a future payout
   integration) transfers the money and marks them `paid` or `failed`.
4. Real legal text, rate card, offers and catalog content signed off by the owners.
5. A security review, a load test, and a restore drill on the real infrastructure.

## Production configuration (`SPRING_PROFILES_ACTIVE=prod`)

Required, no defaults: `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `JWT_SECRET`, `OTP_PEPPER`,
`DATA_ENCRYPTION_KEY`, `STORAGE_DIR`, `CORS_ALLOWED_ORIGINS`. Full list: `shared/env/variables.md`.

- Generate each secret separately: `openssl rand -base64 48`. Keep them in a secret manager.
- There is no default profile. Production and staging refuse to start with example or development secrets,
  simulated providers, phone admin sign-in or Swagger, and name every problem found.
- Secrets must differ from each other.
- Terminate TLS at a reverse proxy that sets `X-Forwarded-For` and `X-Forwarded-Proto`, and do not expose the
  application port directly (the rate limits use the client address).
- Database user: owner of its own database, not a superuser. Require TLS (`?sslmode=verify-full`).
- `STORAGE_DIR` must be a persistent volume. For more than one instance it must be shared, or `FileStore`
  replaced: write another `BlobStore` (it only ever receives encrypted bytes).

- Request bodies other than file uploads are capped at 1 MB (`platform.http.max-body-bytes`); a larger one gets
  413. Keep the proxy's own body limit (nginx `client_max_body_size`) at 6 MB or more so photo uploads pass,
  and send HSTS from the proxy.

Admin limits (defaults): `admin.rate.requests-per-minute=600`, `admin.rate.changes-per-minute=120`,
`admin.rate.exports-per-minute=10`, and `admin.approval-hold=24h` (a login created or reset through the API
cannot approve money or sensitive changes during that time).

## Rotating the encryption key

1. Back up the database, `STORAGE_DIR` and the current key.
2. Set `DATA_ENCRYPTION_KEY` to the new key and `DATA_ENCRYPTION_PREVIOUS_KEYS` to the old one. Restart
   **every** server before anything else, so all of them can read both.
   (With several servers, first give all of them the new key as a previous key, then switch.)
3. As a super administrator: `POST /api/v1/admin/security/reencrypt`. Repeat until `failed` is 0.
4. Remove the old key from `DATA_ENCRYPTION_PREVIOUS_KEYS`. Keep it archived as long as old backups exist.

## Build and run

```bash
docker build -t hercare-backend:<version> backend
docker run -d --env-file /secure/hercare.env -v hercare-uploads:/app/storage -p 127.0.0.1:8080:8080 hercare-backend:<version>
```

The Docker image has not been built or run on the development machine (no Docker daemon there). CI builds it and runs it with the production profile against a new database (`scripts/ci/container-check.sh`).

## Health and monitoring

| Check | Meaning |
|---|---|
| `/actuator/health/liveness` | restart the container if it fails |
| `/actuator/health/readiness` | send traffic only while UP (includes the database) |

Logs are one JSON object per line in prod; every request line carries `requestId` (also returned as
`X-Request-Id`). Alert on:

- any `ERROR` line; `SOS raised` needs a person immediately (also `GET /api/v1/admin/safety-events`);
- sustained 5xx, 429 or 503 (`SMS_UNAVAILABLE`, `PAYMENT_UNAVAILABLE`) responses;
- refunds left `PENDING` and payouts left `processing`;
- database connections near `DB_POOL_SIZE`, disk space for `STORAGE_DIR`.

No metrics endpoint or alerting service is configured; add one with the hosting choice.

## Backup and recovery

Back up the database and `STORAGE_DIR` together. Keep two secrets apart from the backups and from each
other: `BACKUP_PASSPHRASE` (opens the backup) and `DATA_ENCRYPTION_KEY` (opens the uploads and the
encrypted fields inside it). A restore needs both.

`db-backup.ps1` writes `backups/<stamp>/` with:
- `<db>.dump.gpg` and `storage.tar.gpg`: encrypted with GnuPG (AES-256, integrity protected). Nothing readable
  is written to disk on the way.
- `SHA256SUMS` and `manifest.json`: what the backup holds.

It reads the whole backup back before reporting success. It needs `gpg` and `tar`, which ship with Git for Windows
and Windows 10 or later.

```powershell
$env:PGPASSWORD="<password>"; $env:BACKUP_PASSPHRASE="<passphrase>"
.\scripts\db-backup.ps1 -HostName <host> -User <user> -Database helper_app -StorageDir <dir>
.\scripts\db-backup-verify.ps1 -BackupDir backups\<stamp>
.\scripts\db-restore.ps1 -BackupDir backups\<stamp> -NewDatabase helper_app_restored -StorageDir <new empty folder>
```

- **Verify:** `db-backup-verify.ps1` checks the checksums, the passphrase and the integrity, and reads the dump
  and archive to the end. It needs no database. Run it on a schedule and on the off-site copy.
- **Restore:** checks all of that first. It only creates a new database and an empty storage folder.
- **Switching over:** change `DB_URL` and `STORAGE_DIR`, and set the `DATA_ENCRYPTION_KEY` the data was sealed with.
- **Wrong key:** the backend refuses to start when its keys do not match the stored data. The error names the
  table and key id.
- **Without the scripts:** `gpg --decrypt helper_app.dump.gpg > helper_app.dump` opens a backup on any machine.
- **Older unencrypted backups:** `db-restore.ps1 -DumpFile <file>.dump` still restores them.

Schedule daily dumps plus continuous WAL archiving (or a managed database with point-in-time recovery),
and keep copies off the server.

## Database connections (several instances, Cloud SQL)

One instance opens at most `DB_POOL_SIZE` (default 10) plus `DB_RATE_LIMIT_POOL_SIZE` (default 3)
connections. Size the database so that:

```
highest number of instances x (DB_POOL_SIZE + DB_RATE_LIMIT_POOL_SIZE) + spare  <=  max_connections
```

- Count both versions during a rolling release: briefly there can be twice as many instances.
- Keep spare for the database's own superuser slots, backups, monitoring and an operator.
- Where instances scale automatically, set a maximum number of instances that satisfies the formula.
  Read `max_connections` from the chosen database; it differs between sizes.
- Driver settings such as a socket factory or TLS may be given in `DB_URL` or as
  `spring.datasource.hikari.data-source-properties.*`; both pools receive them (`RateLimiterPoolTest`).

Measured locally: three instances on one PostgreSQL, 16,339 booking requests from 150 parallel callers,
peaked at exactly 39 connections (3 x 13) with no server error and no "connection not available".
Cloud SQL itself has not been tried.

## Release and rollback

V16 adds checks, protective triggers, indexes and one function, and changes no stored value.

1. Take a backup. 2. Deploy the new image; Flyway migrates on start. 3. Wait for readiness. 4. Smoke test
sign-in, catalog and a booking.

PostGIS is optional. If it is installed later, restart the backend so that the spatial indexes are created.
V14 adds one table, one view, columns and triggers, and extends the booking total check with travel; see [business configuration](business-configuration.md).
V15 adds the Marketing and Auditor roles, one column on admin accounts, indexes, accepts any city name for
zones, and stops changes to the audit log. It removes no rows. Building its indexes blocks writes to those
tables briefly, so run it in a quiet period on a large database.

Rollback: redeploy the previous image tag. Migrations are forward only. V1 to V13 remove no rows, but **a build
from before V13 cannot read the encrypted contact, reference, nominee and birth date values, or anything
encrypted after V13**, so going back means restoring the backup taken in step 1. An older
build also expects `users.full_name` to be filled, so after expert accounts exist, prefer fixing forward.
If the data itself is wrong, restore into a new database and repoint `DB_URL`.

## Scheduled work

Inside the application, every minute: expire unanswered offers, close unpaid drafts after 30 minutes, cancel
and fully refund instant visits nobody took within 5 minutes (scheduled ones within 60 minutes of the start),
send visit reminders, flag overdue visits, purge old location history, chat and idempotency keys. It is
safe to run on several instances, as are the message outbox (batches are claimed) and chat (each server
relays what the others stored, within 2 s). Dispatch itself happens when an online expert's app polls for an offer.
