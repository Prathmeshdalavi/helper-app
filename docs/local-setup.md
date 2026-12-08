# Local setup

No third-party account or key is needed.

1. PostgreSQL running, with a database `helper_app`.
2. Set `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` (names in `.env.example`).
3. `scripts/run-backend.ps1`. Flyway creates or upgrades the schema; **take a backup first** with `scripts/db-backup.ps1`.
4. The OTP appears in the backend console ("OTP for +91******1234 is ....").
5. Swagger: http://localhost:8080/swagger-ui.html

Tests need a separate database whose name contains `test`: set `TEST_DB_URL`, `TEST_DB_USER`,
`TEST_DB_PASSWORD`, `DB_URL` (the same test database, for the start-up test) and run
`scripts/run-backend.ps1 -Test`.

## First administrator
Set `ADMIN_EMAIL`, `ADMIN_PASSWORD` (12+ characters) and `ADMIN_PHONE` (a number not used by a customer or
worker) before the first start. Then `POST /api/v1/auth/admin/login` with email and password returns an
authenticator secret; add it to an authenticator app and send the same request with `code`.

## Separate database roles (shared environments)
Run `database/roles.sql` as a superuser, connect the app as `helper_service`, and give Flyway the owner:
`SPRING_FLYWAY_USER=helper_migrator`, `SPRING_FLYWAY_PASSWORD=...`. Tables that already exist belong to
whoever created them; move their ownership to `helper_migrator` first, after a backup.
