# HerCare: home helper services platform

Monorepo: one repository, deployable parts.

| Folder | What | Stack |
|---|---|---|
| `backend/` | REST API, auth, bookings, payments, notifications | Spring Boot 4.1, Java 17, Maven |
| `mobile/customer_app/` | Customer app, Android and iOS | Flutter, Riverpod, go_router, Dio |
| `mobile/worker_app/` | Worker app, Android and iOS | Flutter |
| `admin-web/` | Admin dashboard | React, TypeScript, Vite |
| `database/` | Local DB init, seeds, data-model docs (schema = Flyway in `backend/`) | PostgreSQL 16 |
| `shared/` | Cross-app contracts and env documentation | JSON, Markdown |
| `docs/` | Architecture, API conventions, security, workflow | Markdown |

## Quick start

```bash
cp .env.example .env
docker compose up -d                       # PostgreSQL

cd backend && SPRING_PROFILES_ACTIVE=dev ./mvnw spring-boot:run   # http://localhost:8080/api/v1/system/ping
                                           # PowerShell: scripts\run-backend.ps1
cd mobile/customer_app && flutter run --dart-define-from-file=env/dev.json
cd admin-web && npm install && npm run dev # http://localhost:5173
```

Requires JDK 17, Flutter 3.x, Node 22, Docker. Read `docs/onboarding.md` next. Backend details (run, test, deploy, API) are in `backend/docs/`.
