# Local setup

No third-party account or key is needed.

1. PostgreSQL running, with a database `helper_app`.
2. Set `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` (names in `.env.example`).
3. `scripts/run-backend.ps1`. Flyway creates or upgrades the schema on start, so read "Upgrading" first.
4. The OTP appears in the backend console ("OTP for +91******1234 is ....").
5. Swagger: http://localhost:8080/swagger-ui.html

Tests need a separate database whose name contains `test`: set `TEST_DB_URL`, `TEST_DB_USER`,
`TEST_DB_PASSWORD`, `DB_URL` (the same test database, for the start-up test) and run
`scripts/run-backend.ps1 -Test`.

## Upgrading a database that holds data
Starting the backend upgrades the database it points at. Rehearse on a copy first; the source is only read:
```powershell
scripts/db-upgrade-rehearsal.ps1 -Source helper_app -Copy helper_app_rehearsal -User postgres
```
(Set `$env:PGPASSWORD` first, and build the jar with `mvnw package`.) It prints row counts before and after.
Then back up with `scripts/db-backup.ps1` (it needs `$env:BACKUP_PASSPHRASE`) and only then start the backend on the real database.
The rehearsal's work files go to `backups\rehearsal` (`-WorkDir`), and its copy of the data is removed at the end.

Upgrading to V13 also **encrypts** emergency contacts, references, nominee names and birth dates on the
first start, with `DATA_ENCRYPTION_KEY`. Use the same key every time afterwards, and back up first: an older
build cannot read those values.

## First administrator
Set `ADMIN_EMAIL`, `ADMIN_PASSWORD` (12+ characters) and `ADMIN_PHONE` (a number not used by a customer or
worker) before the first start. Then `POST /api/v1/auth/admin/login` with email and password returns an
authenticator secret; add it to an authenticator app and send the same request with `code`.

## Separate database roles (shared environments)
Run `database/roles.sql` as a superuser, connect the app as `helper_service`, and give Flyway the owner:
`SPRING_FLYWAY_USER=helper_migrator`, `SPRING_FLYWAY_PASSWORD=...`. Tables that already exist belong to
whoever created them; move their ownership to `helper_migrator` first, after a backup.
If you ran `roles.sql` before V13, also run:
`REVOKE SELECT ON incident_evidence, sms_outbox FROM helper_readonly;`

Newer toolchain (JDK 21, PostgreSQL 17, PostGIS, Docker): [toolchain setup](toolchain-setup.md).
