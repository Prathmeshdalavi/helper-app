# API conventions

- Base path `/api/v1`. Breaking changes ship as `/api/v2`.
- JSON, `camelCase` fields, ISO-8601 UTC timestamps, UUID ids, money in rupees (INR) on the wire and integer paise in the database.
- Plural nouns: `GET /bookings`, `POST /bookings`, `GET /bookings/{id}`.
- Lists are capped (usually the latest 100); the apps do not page yet.
- Money-moving POSTs require an `Idempotency-Key` header.

## Envelope

```json
{ "success": true,  "data": { }, "timestamp": "2026-11-19T10:00:00Z" }
{ "success": false, "error": { "code": "VALIDATION_FAILED", "message": "…", "details": { "phone": "invalid" } }, "timestamp": "…" }
```

Error codes and HTTP statuses: `shared/contracts/error-codes.json`.
Public routes: the pre-login auth steps, `/api/v1/system/ping`, `/actuator/health/**`, and the signed payment
webhook. The full access table is `backend/src/main/java/com/helper_backend/config/SecurityRules.java`.
Roles: `/api/v1/admin/**` ADMIN, `/api/v1/experts/**` HELPER, booking and payment routes CUSTOMER.
