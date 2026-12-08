#!/usr/bin/env bash
# CI only (Linux runner). Runs the built image as production would, against a new empty database:
# unsafe settings are refused, the application starts, reaches the database, applies every migration,
# answers its health endpoints and survives a restart. All secrets are generated for this run.
set -euo pipefail
image="${1:?usage: container-check.sh <image>}"
root="$(cd "$(dirname "$0")/../.." && pwd)"
export PGPASSWORD=ci_password
sql() { psql -h localhost -U hercare -v ON_ERROR_STOP=1 -qtA "$@"; }
fail() { echo "::error title=Container check::$1"; docker logs hercare 2>&1 | tail -60 || true; exit 1; }
work="$(mktemp -d)"
trap 'docker rm -f hercare >/dev/null 2>&1 || true; rm -rf "$work"' EXIT

password="$(openssl rand -hex 24)"
sql -d hercare_test -c "create role hercare_smoke login password '$password'"
sql -d hercare_test -c 'create database hercare_smoke owner hercare_smoke'
(
  umask 077
  cat > "$work/ok.env" <<EOF
DB_URL=jdbc:postgresql://localhost:5432/hercare_smoke
DB_USERNAME=hercare_smoke
DB_PASSWORD=$password
JWT_SECRET=$(openssl rand -hex 32)
OTP_PEPPER=$(openssl rand -hex 32)
DATA_ENCRYPTION_KEY=$(openssl rand -hex 32)
CORS_ALLOWED_ORIGINS=https://admin.invalid
EOF
)

# 1. The image refuses development settings.
sed 's/^JWT_SECRET=.*/JWT_SECRET=dev-only-secret-change-me-0123456789-abcdef/' "$work/ok.env" > "$work/bad.env"
if timeout 120 docker run --rm --network host --env-file "$work/bad.env" "$image" > "$work/bad.log" 2>&1; then
  fail "The container started with a development secret"
fi
grep -q "Unsafe configuration" "$work/bad.log" || { tail -40 "$work/bad.log"; fail "It stopped, but not because of the startup guard"; }

# The slim runtime image must be able to shape Devanagari for PDF reports.
docker run --rm --entrypoint java "$image" -Djava.awt.headless=true -cp /app/app.jar \
  -Dloader.main=com.helper_backend.modules.admin.service.PdfPages org.springframework.boot.loader.launch.PropertiesLauncher \
  > "$work/pdf.log" 2>&1 || { tail -30 "$work/pdf.log"; fail "Devanagari PDF export does not work in the image"; }
echo "::notice title=PDF check::$(tail -1 "$work/pdf.log")"

# 2. Start, then wait for readiness (which includes the database).
ready() {
  for _ in $(seq 1 60); do
    curl -fsS http://localhost:8080/actuator/health/readiness 2>/dev/null | grep -q '"status":"UP"' && return 0
    [ "$(docker inspect -f '{{.State.Running}}' hercare)" = true ] || return 1
    sleep 2
  done
  return 1
}
docker run -d --name hercare --network host --env-file "$work/ok.env" "$image" >/dev/null
ready || fail "The application did not become ready"
curl -fsS http://localhost:8080/actuator/health/liveness | grep -q '"status":"UP"' || fail "Liveness is not UP"

status() { curl -s -o /dev/null -w '%{http_code}' "http://localhost:8080$1"; }
[ "$(status /api/v1/system/ping)" = 200 ] || fail "Ping did not answer 200"
[ "$(status /api/v1/users/me)" = 401 ] || fail "A protected endpoint did not answer 401"
[ "$(status /v3/api-docs)" != 200 ] || fail "API documentation is exposed in production"
connections="$(sql -d hercare_test -c "select count(*) from pg_stat_activity where datname = 'hercare_smoke' and usename = 'hercare_smoke'")"
[ "$connections" -gt 0 ] || fail "The application holds no database connection"

# 3. Every migration applied, none failed.
files="$(find "$root/backend/src/main/resources/db/migration" -name 'V*__*.sql' | wc -l)"
applied() { sql -d hercare_smoke -c 'select count(*) from flyway_schema_history where success and version is not null'; }
broken="$(sql -d hercare_smoke -c 'select count(*) from flyway_schema_history where not success')"
[ "$(applied)" = "$files" ] && [ "$broken" = 0 ] || fail "Flyway applied $(applied) of $files migrations, $broken failed"
tables="$(sql -d hercare_smoke -c "select count(*) from information_schema.tables where table_schema = 'public' and table_type = 'BASE TABLE'")"
# The same value on every database version means they all built the same schema.
fingerprint="$(sql -d hercare_smoke -c "
  select md5(string_agg(x, ',' order by x collate \"C\")) from (
    select concat_ws(':', table_name, column_name, data_type, is_nullable, character_maximum_length) x
      from information_schema.columns where table_schema = 'public'
    union all
    select concat_ws(':', conrelid::regclass, conname, contype) from pg_constraint
     where connamespace = 'public'::regnamespace and contype <> 'n') s")"

# 4. A restart re-validates the applied migrations and changes nothing.
docker restart hercare >/dev/null
ready || fail "The application did not become ready after a restart"
[ "$(applied)" = "$files" ] || fail "The migration history changed on restart"

# 5. The image's own health check passes too.
health=starting
for _ in $(seq 1 75); do
  health="$(docker inspect -f '{{.State.Health.Status}}' hercare)"
  [ "$health" = starting ] || break
  sleep 2
done
[ "$health" = healthy ] || fail "Docker health check is '$health'"

line="Container healthy, readiness UP, Flyway $files/$files migrations, $tables tables, schema $fingerprint, restart OK, development secret refused"
echo "$line"
echo "::notice title=Container check::$line"
printf '## Container, database and migrations\n\n%s\n\n' "$line" >> "$GITHUB_STEP_SUMMARY"
