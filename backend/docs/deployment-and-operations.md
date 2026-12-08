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
- `DATA_ENCRYPTION_KEY` cannot be changed without re-encrypting stored files and payout details; there is no
  rotation tool yet.
- Terminate TLS at a reverse proxy that sets `X-Forwarded-For` and `X-Forwarded-Proto`, and do not expose the
  application port directly (the rate limits use the client address).
- Database user: owner of its own database, not a superuser. Require TLS (`?sslmode=verify-full`).
- `STORAGE_DIR` must be a persistent volume. For more than one instance it must be shared, or `FileStore`
  replaced with object storage.
- Swagger and the OpenAPI endpoint are off, and the `log` SMS and `sandbox` payment providers refuse to start.

## Build and run

```bash
docker build -t hercare-backend:<version> backend
docker run -d --env-file /secure/hercare.env -v hercare-uploads:/app/storage -p 127.0.0.1:8080:8080 hercare-backend:<version>
```

The Docker image has not been built or run on the development machine (no Docker daemon there); CI builds it.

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

Back up together: the database, `STORAGE_DIR`, and (separately, securely) `DATA_ENCRYPTION_KEY`.

```powershell
$env:PGPASSWORD="<password>"; .\scripts\db-backup.ps1 -HostName <host> -User <user> -Database helper_app -StorageDir <dir>
```

```powershell
.\scripts\db-restore.ps1 -DumpFile backups\<stamp>\helper_app.dump -NewDatabase helper_app_restored
```

Restore always goes into a new database; switch by changing `DB_URL`. Schedule daily dumps plus continuous
WAL archiving (or a managed database with point-in-time recovery), and keep copies off the server.

## Release and rollback

1. Take a backup. 2. Deploy the new image; Flyway migrates on start. 3. Wait for readiness. 4. Smoke test
sign-in, catalog and a booking.

Rollback: redeploy the previous image tag. Migrations are forward only. V1 to V12 remove no data, but an older
build also expects `users.full_name` to be filled, so after expert accounts exist, prefer fixing forward.
If the data itself is wrong, restore into a new database and repoint `DB_URL`.

## Scheduled work

Inside the application, every minute: expire unanswered offers, close unpaid drafts after 30 minutes, cancel
and fully refund instant visits nobody took within 5 minutes (scheduled ones within 60 minutes of the start),
send visit reminders, flag overdue visits, purge old location history, chat and idempotency keys. It is
safe to run on several instances. Dispatch itself happens when an online expert's app polls for an offer.
