# Run the backend locally (Windows)

Needs JDK 17 and PostgreSQL 16 or newer (Docker, or an installed server). All commands start in the
repository root unless a `cd` is shown.

## 1. Database: pick one

### A. Docker Desktop (running)

```powershell
docker compose up -d
```

Creates `helper_app`, user `hercare`, password `hercare_dev_password`: the dev defaults, nothing else to set.
If port 5432 is already taken by an installed PostgreSQL, set `DB_PORT=5433` in `.env` and
`DB_URL=jdbc:postgresql://localhost:5433/helper_app` for the backend.

### B. Installed PostgreSQL (psql on PATH, or use its full path)

Create a separate database so existing data is not touched (you are asked for the `postgres` password):

```powershell
psql -U postgres -c "CREATE ROLE hercare LOGIN PASSWORD 'hercare_dev_password';" -c "CREATE DATABASE helper_app_dev OWNER hercare;"
```

then set `DB_URL=jdbc:postgresql://localhost:5432/helper_app_dev` (below).

> **Using an existing database:** on start, Flyway upgrades it to the latest version (V5 to V12 add
> tables, columns and rows, widen two check constraints and relax `users.full_name` to nullable). Rehearse
> it on a copy with `scripts\db-upgrade-rehearsal.ps1`, and back it up first:
> `scripts\db-backup.ps1 -Database helper_app -User postgres` (set `$env:BACKUP_PASSPHRASE` first).

## 2. Start the backend

### Windows CMD

```bat
cd backend
set SPRING_PROFILES_ACTIVE=dev
set DB_URL=jdbc:postgresql://localhost:5432/helper_app_dev
set DB_USERNAME=hercare
set DB_PASSWORD=hercare_dev_password
set ADMIN_PHONES=9000000013
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.jvmArguments=-Djdk.net.unixdomain.tmpdir=C:\no-such-dir-for-nio"
```

### VS Code terminal (PowerShell)

```powershell
$env:DB_URL="jdbc:postgresql://localhost:5432/helper_app_dev"; $env:DB_USERNAME="hercare"; $env:DB_PASSWORD="hercare_dev_password"; $env:ADMIN_PHONES="9000000013"
```

```powershell
powershell -ExecutionPolicy Bypass -File scripts\run-backend.ps1
```

The backend has no default profile. `scripts/run-backend.ps1` sets `dev`; running it any other way needs
`SPRING_PROFILES_ACTIVE`.

If `DB_USER` / `DB_PASSWORD` are already set in your environment they are picked up, so check them.

**About the JVM option:** on the Windows build this was developed on, Java 17 fails to start the web server
with `Unable to establish loopback connection`. The option makes Java use loopback TCP instead. It is harmless
where the problem does not occur.

## 3. Check it

| What | URL |
|---|---|
| Health | http://localhost:8080/actuator/health |
| Readiness (includes database) | http://localhost:8080/actuator/health/readiness |
| Ping | http://localhost:8080/api/v1/system/ping |
| Swagger UI (dev only) | http://localhost:8080/swagger-ui/index.html |

```powershell
Invoke-RestMethod -Method Post -Uri http://localhost:8080/api/v1/auth/send-otp -ContentType "application/json" -Body '{"phone":"9000000011"}'
```

The dev profile prints the OTP in the backend console (`DEV-ONLY sms provider: OTP for ... is ....`).
UPI payments use the sandbox: finish them with `POST /api/v1/payments/{id}/sandbox-complete`.
A new expert can go online only after an admin (a number listed in `ADMIN_PHONES`) verifies the documents.

Sample hospitals, extra shifts and an update: run `database/seeds/dev-seed.sql` against your dev database.

## 4. Tests

Integration tests need a **separate** database whose name contains `test`; they cancel waiting bookings in it.

```powershell
psql -U postgres -c "CREATE DATABASE hercare_test OWNER hercare;"
```

```powershell
$env:TEST_DB_URL="jdbc:postgresql://localhost:5432/hercare_test"; $env:TEST_DB_USER="hercare"; $env:TEST_DB_PASSWORD="hercare_dev_password"; $env:DB_URL=$env:TEST_DB_URL; $env:DB_USERNAME="hercare"; $env:DB_PASSWORD="hercare_dev_password"
```

```powershell
powershell -ExecutionPolicy Bypass -File scripts\run-backend.ps1 -Test
```

Without `TEST_DB_URL` the database tests cannot run: some are skipped and the rest fail. CI always sets it and fails if any test is skipped or missing.

Or let a script create a new database, run everything and drop that database again:

```powershell
powershell -ExecutionPolicy Bypass -File scripts\test-isolated.ps1 -Port 5432 -User postgres
```

## 5. Postman

Import `backend/docs/postman/HerCare.postman_collection.json`. Run a `send-otp` request, copy the code into the
`otp` collection variable, then run the matching `verify-otp`. Start the backend with `ADMIN_PHONES` equal to
the `adminPhone` variable.
