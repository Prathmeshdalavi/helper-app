# Setting up JDK 21, PostgreSQL 17, PostGIS and Docker

**What has been checked:** all backend tests pass on JDK 21.0.5 (the one bundled with Android Studio), and
`docker compose config` accepts the version overrides. **Not checked:** PostgreSQL 17, PostGIS, building or
running any Docker image. The installation steps below were not tried here. Every step installs beside what you have. Do not uninstall JDK 17 or
PostgreSQL 18, and do not point anything at `helper_app` while trying these.

## Before you start
- This laptop had under 1 GB of free memory and about 11 GB free on C:. Docker Desktop with a database
  and the backend needs several GB of each. Close the emulator and free disk space first.
- Back up: `scripts/db-backup.ps1`.

## 1. JDK 21
Without installing anything:
```powershell
.\scripts\test-isolated.ps1 -Port 5432 -User postgres -JavaHome 'C:\Program Files\Android\Android Studio\jbr'
```
To install one instead, check the package name, then install:
```powershell
winget search Oracle.JDK.21
```
```powershell
winget install --id Oracle.JDK.21
```
Use it for one terminal only, so JDK 17 stays the default:
```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21'
```
```powershell
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
```
```powershell
java -version
```
The project targets Java 17 and should run on 21 unchanged. To compile for 21, set `java.version` in
`backend/pom.xml` after the tests pass on 21, and tell your teammate.

## 2. PostgreSQL 17 and PostGIS
Install the EDB installer for version 17 from postgresql.org. In the installer choose **port 5435**
(5432 is your current server) and a new data directory. At the end, run Stack Builder and add
**PostGIS** for version 17. Then, as that server's `postgres` user:
```powershell
& 'C:\Program Files\PostgreSQL\17\bin\createdb.exe' -p 5435 -U postgres helper_test
```
```powershell
& 'C:\Program Files\PostgreSQL\17\bin\psql.exe' -p 5435 -U postgres -d helper_test -c "CREATE EXTENSION postgis"
```
Run the tests against it:
```powershell
$env:TEST_DB_URL = 'jdbc:postgresql://127.0.0.1:5435/helper_test'
```
Also set `TEST_DB_USER`, `TEST_DB_PASSWORD` and `DB_URL` (same URL), then run `scripts/run-backend.ps1 -Test`.

The schema does not use PostGIS yet: distances are computed in SQL and Java. Using it means one new
migration (a `geography` column and a GiST index on addresses, experts and zones) and it must wait until
every environment has the extension, or start-up fails.

## 3. Docker
Start Docker Desktop and wait until it says running. Then:
```powershell
docker info
```
```powershell
docker compose up --build
```
To check Java 21 with PostgreSQL 17 and PostGIS in containers, apart from your normal volume (set the five
values only in this terminal):
```powershell
$env:POSTGRES_IMAGE='postgis/postgis:17-3.5'; $env:JAVA_VERSION='21'; $env:SPRING_PROFILES_ACTIVE='dev'; $env:DB_PORT='5436'; $env:DB_NAME='helper_verify'
```
```powershell
docker compose -p hercare-verify --profile app up -d --build
```
```powershell
Invoke-RestMethod http://localhost:8080/actuator/health/readiness
```
```powershell
docker compose -p hercare-verify down
```
The first run downloads images (several hundred MB). CI (`backend-ci.yml`) is set to test three
combinations (Java 17 with PostgreSQL 16, Java 21 with 17, Java 21 with PostGIS 17) once the branch is pushed.

`docker-compose.yml` defaults to `postgres:16-alpine`. Its data volume cannot be opened by a different
major version: moving to 17 means dump and restore, or a new volume name. Testcontainers can be added
once Docker runs reliably here.
