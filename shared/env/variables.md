# Environment variables

| Variable | Used by | Notes |
|---|---|---|
| `DB_URL` | backend | JDBC URL. Dev default `jdbc:postgresql://localhost:5432/helper_app`. Required in prod. |
| `DB_USERNAME` / `DB_PASSWORD` | backend, compose | Dev default `hercare` / `hercare_dev_password` (`DB_USER` still accepted in dev). Required in prod. |
| `DB_POOL_SIZE` | backend | Connection pool size, default 20. |
| `DB_NAME` / `DB_PORT` | docker compose | Local PostgreSQL container. |
| `JWT_SECRET` | backend | 32+ bytes. No default in prod. |
| `OTP_PEPPER` | backend | 32+ bytes. No default in prod. |
| `DATA_ENCRYPTION_KEY` | backend | 32+ bytes. Encrypts KYC files, photos, bank details. **Back it up; losing it loses that data.** |
| `DATA_ENCRYPTION_PREVIOUS_KEYS` | backend | Only during key rotation: older keys, comma separated. |
| `STORAGE_DIR` | backend | Directory for encrypted uploads. Required in prod, on a persistent volume. |
| `ADMIN_PHONES` | backend | Comma separated 10 digit numbers allowed to sign in as admin. Empty means none. |
| `SMS_PROVIDER` | backend | `log` (dev), `http` (relay) or `none`. |
| `SMS_HTTP_URL` / `SMS_HTTP_TOKEN` | backend | Relay endpoint (https in prod) and bearer token. |
| `PAYMENTS_PROVIDER` | backend | `sandbox` (dev only) or `none`. |
| `PAYMENTS_WEBHOOK_SECRET` | backend | 32+ bytes, shared with the gateway. |
| `CORS_ALLOWED_ORIGINS` | backend | Comma separated admin web origins. |
| `SPRING_PROFILES_ACTIVE` | backend | **Required**, no default: `dev` (your computer), `staging` or `prod`. |
| `PORT` | backend | HTTP port, default 8080. |
| `TEST_DB_URL` / `TEST_DB_USER` / `TEST_DB_PASSWORD` | tests | A dedicated database whose name contains `test`. |
| `VITE_API_BASE_URL` | admin-web | Public value only. |
| `API_BASE_URL`, `APP_ENV` | mobile | Via `--dart-define-from-file=env/<env>.json`. Public values only. |

Rules: real values never enter git; only `.env.example` files do. Anything shipped
to a browser or app binary is public, so it can never be a secret.
