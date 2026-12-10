#!/usr/bin/env bash
# Checks a running dashboard container (nginx) that forwards /api to a backend.
#   bash scripts/container-check.sh http://localhost:8088
set -euo pipefail
BASE=${1:?usage: container-check.sh <dashboard url>}

fail() {
  echo "::error title=Dashboard container::$1"
  exit 1
}
headers() { curl -sS -m 30 -D - -o /dev/null "$@" | tr -d '\r'; }
login_status() {
  curl -sS -m 30 -o /dev/null -w '%{http_code}' -X POST "$BASE/api/v1/auth/admin/login" -H "Origin: $1" "${@:2}" \
    -H 'Content-Type: application/json' -d '{"email":"nobody@example.test","password":"not a password"}'
}

page=$(headers "$BASE/bookings/deep-link")
grep -q "^HTTP/1.1 200" <<<"$page" || fail "A deep link does not open the app"
for header in "Content-Security-Policy: default-src 'self'" "X-Frame-Options: DENY" "X-Content-Type-Options: nosniff" \
  "Referrer-Policy: no-referrer" "Cache-Control: no-cache"; do
  grep -qi "^$header" <<<"$page" || fail "The page is missing: $header"
done

asset=$(curl -sS -m 30 "$BASE/" | grep -o '/assets/[^"]*\.js' | head -n 1)
[ -n "$asset" ] || fail "No script in the page"
script=$(headers -H "Accept-Encoding: gzip" "$BASE$asset")
grep -qi "^Content-Encoding: gzip" <<<"$script" || fail "Scripts are not compressed"
grep -qi "^Cache-Control: max-age=31536000" <<<"$script" || fail "Scripts are not cached"
grep -qi "^Content-Security-Policy:" <<<"$script" || fail "Scripts are missing the security headers"
[ "$(curl -sS -m 30 -o /dev/null -w '%{http_code}' "$BASE/assets/missing.js")" = 404 ] || fail "A missing file is not 404"

# The backend answers its own origin (401: wrong password) and refuses any other (403).
[ "$(login_status "$BASE")" = 401 ] || fail "The dashboard's own origin is not accepted"
[ "$(login_status http://other.example.test)" = 403 ] || fail "A foreign origin is not refused"
[ "$(login_status https://admin.example.test -H 'Host: admin.example.test' -H 'X-Forwarded-Proto: https')" = 401 ] ||
  fail "Behind an HTTPS proxy the dashboard's origin is not accepted"

echo "::notice title=Dashboard container::routing, security headers, compression, caching and same-origin proxy verified"
