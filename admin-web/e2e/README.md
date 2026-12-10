# Browser tests

They change data and read one-time codes from the backend log, so they run only against a **local
backend on a new, empty database** whose name contains `test` or `e2e`. They refuse anything else.

1. Create an empty PostgreSQL database, for example `hercare_admin_dev_test`.
2. Start the backend on port 8090 with the `dev` profile against it, writing its log to a file, with:
   `ADMIN_EMAIL=owner@e2e.test`, `ADMIN_PASSWORD` and `ADMIN_PHONE` as in `support/env.mjs`, and
   `--rules.enforce-operating-hours=false --admin.rate.requests-per-minute=100000
   --admin.rate.changes-per-minute=100000 --admin.rate.exports-per-minute=1000`.
3. Seed it once, then run the tests straight away (an unassigned instant booking is cancelled by the
   backend after a while):

```
E2E_BACKEND_LOG=/path/to/backend.log npm run e2e:seed
npm run e2e
```

Run them again only after recreating the database and seeding.

| Variable | Default |
| --- | --- |
| `E2E_API` | `http://127.0.0.1:8090/api/v1` |
| `E2E_DB`, `E2E_PGHOST`, `E2E_PGPORT`, `E2E_PGUSER` | `hercare_admin_dev_test`, `127.0.0.1`, `5434`, `hercare` |
| `E2E_PSQL` | `psql` on the PATH |
| `E2E_BROWSER` | `msedge` (an installed browser; nothing is downloaded) |
| `SCREENSHOTS=1` | also saves page pictures to `docs/screenshots` |
| `E2E_BASE_URL` | test an already running dashboard (the nginx image) instead of building one |
| `E2E_SECURE_COOKIE=1` | expect a `Secure` refresh cookie (backend started with `--admin.insecure-cookie=false`) |

## Load times

With the same seeded backend and a running dashboard, `node e2e/performance.mjs` reports the median of
five cold visits, unthrottled and on a slow connection.

`.state.json` holds the test authenticator secrets of the last seed. It is ignored by git.
