# Admin dashboard integration guide

For the developer of the admin dashboard. The dashboard (`admin-web/`) does not call any of these APIs yet.
The tables and examples below the "Roles and permissions" heading were generated from a running backend with
dummy data.

## Basics

- Base path `/api/v1`. Every JSON answer is `{success, data, error, timestamp}`; `error` is
  `{code, message, details}` where `details` names the wrong field.
- Send `Authorization: Bearer <accessToken>`. The refresh token is an HttpOnly, SameSite=Strict cookie, so call
  the auth endpoints with `credentials: "include"`. The dashboard must be served from the same site as the API.
- Add the dashboard's origin to `CORS_ALLOWED_ORIGINS`.
- **Money:** lists, reports, dashboard and the older operations APIs use **rupees**. Configuration values and the
  pricing preview use **integer paise** (those field names end in `Paise`).
- Times are ISO-8601 UTC. Date filters (`from`, `to`) are calendar days in Asia/Kolkata.

## Sign in

1. `POST /auth/admin/login` with email and password. The first time, the answer has `mfaSetupRequired`, `secret`
   and `otpauthUrl`: show it as a QR code.
2. Call it again with `code` (six digits from the authenticator app). Keep `accessToken` in memory only.
3. `POST /auth/admin/refresh` before the access token expires (15 minutes). A session ends after 15 idle minutes
   and after 12 hours at most.
4. `GET /admin/me` gives the role and permissions; build the menu from them.

Answers to handle: `401` sign in again, `403` the role does not include it, `409 INVALID_STATE` / `CONFLICT`
show the message, `429 RATE_LIMITED` wait a minute (600 requests, 120 changes and 10 exports per minute).

## Suggested sidebar

| Menu | Pages | Main APIs | Permission |
|---|---|---|---|
| Dashboard | Figures, daily chart, open work | `/admin/dashboard` | `dashboard:read` |
| Bookings | List, detail, assign, cancel, money | `/admin/records/bookings`, `/admin/bookings/...` | `bookings` |
| Customers | List, overview, block | `/admin/records/customers`, `/admin/users/{id}` | `users` |
| Workers | List, overview, onboarding, zones, leave | `/admin/records/workers`, `/admin/experts/{id}` | `experts` |
| Verification | Document queue, references, re-verification | `/admin/kyc`, `/admin/kyc-reverification` | `verification` |
| Pricing | Settings by module, preview calculator | `/admin/config/*`, `/admin/pricing/preview` | `config`, `pricing` |
| Policies | Booking, allocation, cancellation settings | `/admin/config/*` | `config` |
| Approvals | Pending changes and their history | `/admin/records/config-versions?state=PENDING_APPROVAL` | `config` |
| Finance | Payments, refunds, payouts, ledger, reports | `/admin/records/*`, `/admin/reports/*` | `finance`, `reports` |
| Areas | Zones, boundaries, waiting list | `/admin/zones*`, `/admin/records/waitlist` | `zones` |
| Offers | Coupons and redemptions | `/admin/coupons`, `/admin/records/coupon-redemptions` | `coupons` |
| Safety | SOS events, incidents | `/admin/safety-events`, `/admin/incidents` | `safety` |
| Support | Chats, complaints | `/admin/support/*`, `/admin/complaints` | `support` |
| Messages | Announcements, templates (`notifications.*`) | `/admin/announcements`, `/admin/config/*` | `announcements` |
| Administration | Admins, audit log, application settings | `/admin/accounts*`, `/admin/records/audit-log` | `accounts`, `audit` |

## Configuration approval workflow

1. `GET /admin/config/settings` lists every setting with its type, rule, scopes, current value, `status` and whether
   you may propose or approve it.
2. `POST /admin/config/preview` checks a value without saving it.
3. `POST /admin/config/drafts`, then `/versions/{id}/submit`.
4. Another administrator opens it, compares `currentValue` and `newValue`, and calls `approve` or `reject`.
5. A future `effectiveFrom` shows as `SCHEDULED`. `rollback` makes a new draft with the earlier value (for a
   scheduled change it cancels it); it needs the same approval.

Screen rules:

- Show `status`. `FULL` works. `PARTIAL` works with the gap in `statusNote`. `FUTURE` is only stored: show it
  as not active and never as a working switch.
- When `needsAppsReady` is true, ask the approver to tick "the apps are ready" (`appsAreReady`).
- Sensitive settings cannot be approved by their author, nor by a login created or reset in the last 24 hours.
- Money settings (pricing, pay, offers, cancellation, tips, payments, payout) are approved by Finance or a
  super admin only.
- Value formats: integers as text (`"2500"`), `true`/`false`, enum names, lists as in each setting's `rule`.
  `value: null` removes an override.

## Pricing preview workflow

1. Let the admin choose service, kind (`INSTANT`/`SCHEDULE`), minutes, start time, zone and worker level.
2. Send the proposed values in `changes` as `{ "setting.key": "value" }`.
3. Show `current` and `proposed` side by side and list `warnings`. Nothing is saved.
4. "Propose these values" creates one draft per changed key.

A preview does not check coupon rules: pass the discount as `discountPaise`.

## Lists and exports

`GET /admin/records` describes each list the role may read: columns, filters, search, date filter, default sort.
`GET /admin/records/{name}?page=0&size=25&sort=-createdAt&q=text&from=2027-01-01&to=2027-01-31&status=...`.
Add `format=csv|xlsx|pdf` to download up to 5,000 rows (header `X-Truncated: true` when more exist). Download
with `fetch` and a Blob, because the request needs the `Authorization` header. All three formats keep Hindi and
Marathi text; other non-Latin scripts show as `?` in the PDF only.

The older list endpoints (`/admin/experts`, `/admin/bookings`, `/admin/payouts` and so on) still return a plain
array of up to 100 items. Use `/admin/records/*` for new screens.

`POST /admin/experts/{id}/earnings` and `POST /admin/experts/{id}/payouts` **require** an `Idempotency-Key`
header (a new UUID per click, the same one when retrying). Without it the answer is `400`.

A refund from a complaint is possible only once the visit is completed or cancelled. Above
`payout.refund-approval-limit-paise` (when set) only Finance or a super admin may give it. A payout at or above
`payout.suspicious-review-threshold-paise` (when set) needs a second administrator's approval before it can be
marked paid.

## Dashboard data

`GET /admin/dashboard` gives: bookings by status and per day, new customers and workers, and open work now
(workers online, documents in review, complaints, safety events, incidents, bookings waiting for a worker).
`money` and `payoutsWaiting` appear only for roles with `finance:read`. `now` also carries
`complaintsPastEscalation`, `safetyEventsPastEscalation`, `lateArrivals`, `workersBelowRating` and
`documentsExpiringSoon`, driven by the matching settings.

## Changes needed in the customer and worker apps

None of these is needed for the dashboard itself. They are needed before an admin switches the matching setting.

| Setting or feature | App change needed |
|---|---|
| `pricing.model`, `pricing.*-option-prices`, `pricing.tax-mode` | Show prices, fee and tax from the API, not built-in text |
| `pricing.travel-slabs` | Show a travel line on the bill |
| `offers.first-booking-coupon` | Show an automatic discount |
| `pay.model` | Worker app rate card must match the new model |
| `cancellation.*` | Printed cancellation text and fee |
| `payments.wallet-top-up-enabled`, bonus settings | Wallet screen |
| `booking.slot-interval-minutes` | Slot picker |
| `visit.completion-code-required` | Worker app must send the completion code |
| `worker.strict-onboarding` | Screens for the extra checks |
| `zones.require-coordinates` | Map pin in the address form |
| `app.min-*-version`, `app.update-mandatory`, `app.feature-flags`, terms and privacy versions, `safety.emergency-contact` | Read `GET /api/v1/app/config` (public, no sign-in) at start; the apps do not call it yet |

## Needs a third party before it really works

SMS and push delivery, UPI collection and refunds, payouts to bank accounts, identity and bank verification,
masked calling, and map travel time are all simulated or manual. See the
[third-party integration guide](../../docs/third-party-integration-guide.md). GST rates are not approved.

## Not available

Customer referral rewards; automatic payouts and reassignment; support ticket assignment and escalation;
editing service names, descriptions or the list of services; custom per-person permissions (permissions
follow the role). A service is switched off with `booking.service-available`.

## Roles and permissions

| Area | SUPER_ADMIN | OPERATIONS | FINANCE | VERIFICATION | SUPPORT | MARKETING | AUDITOR |
|---|---|---|---|---|---|---|---|
| accounts | write | - | - | - | - | - | read |
| announcements | write | write | - | - | - | write | read |
| audit | write | - | - | - | - | - | read |
| bookings | write | write | read | - | write | - | read |
| config | write | write | write | write | write | write | read |
| coupons | write | write | write | - | - | write | read |
| dashboard | write | write | write | write | write | write | read |
| experts | write | write | write | write | - | - | read |
| finance | write | - | write | - | - | - | read |
| operations | write | write | - | - | - | - | read |
| pricing | write | write | write | - | - | write | read |
| reports | write | - | write | - | - | - | read |
| safety | write | write | - | - | write | - | - |
| support | write | - | - | - | write | - | - |
| users | write | write | - | - | write | - | read |
| verification | write | - | - | write | - | - | - |
| zones | write | write | read | - | - | read | read |

"write" includes read. Super admins may do everything. Auditors never open documents or photographs.

## All admin endpoints (88)

| Method | Path |
|---|---|
| POST | `/admin/accounts` |
| GET | `/admin/accounts/roles` |
| PUT | `/admin/accounts/{id}` |
| POST | `/admin/accounts/{id}/reset-credentials` |
| DELETE | `/admin/accounts/{id}/sessions` |
| POST | `/admin/announcements` |
| GET | `/admin/audit-log` |
| GET | `/admin/bookings` |
| GET | `/admin/bookings/{id}` |
| POST | `/admin/bookings/{id}/assign` |
| POST | `/admin/bookings/{id}/cancel` |
| GET | `/admin/bookings/{id}/candidates` |
| GET | `/admin/bookings/{id}/money` |
| GET | `/admin/bookings/{id}/photos/after` |
| GET | `/admin/bookings/{id}/photos/before` |
| POST | `/admin/bookings/{id}/reassign` |
| POST | `/admin/bookings/{id}/reschedule` |
| GET | `/admin/complaints` |
| PUT | `/admin/complaints/{id}` |
| POST | `/admin/config/drafts` |
| POST | `/admin/config/preview` |
| GET | `/admin/config/settings` |
| GET | `/admin/config/settings/{key}` |
| GET | `/admin/config/settings/{key}/history` |
| GET | `/admin/config/versions/{id}` |
| POST | `/admin/config/versions/{id}/approve` |
| POST | `/admin/config/versions/{id}/reject` |
| POST | `/admin/config/versions/{id}/rollback` |
| POST | `/admin/config/versions/{id}/submit` |
| POST | `/admin/config/versions/{id}/withdraw` |
| GET | `/admin/coupons` |
| PUT | `/admin/coupons` |
| GET | `/admin/dashboard` |
| GET | `/admin/experts` |
| GET | `/admin/experts/{id}` |
| POST | `/admin/experts/{id}/earnings` |
| PUT | `/admin/experts/{id}/insurance` |
| GET | `/admin/experts/{id}/onboarding` |
| PUT | `/admin/experts/{id}/onboarding` |
| POST | `/admin/experts/{id}/payouts` |
| PUT | `/admin/experts/{id}/references/{referenceId}/verify` |
| PUT | `/admin/experts/{id}/status` |
| PUT | `/admin/experts/{id}/zones` |
| PUT | `/admin/hospitals` |
| GET | `/admin/incidents` |
| GET | `/admin/incidents/{id}/evidence` |
| GET | `/admin/incidents/{id}/evidence/{evidenceId}/photo` |
| POST | `/admin/incidents/{id}/resolve` |
| GET | `/admin/kyc` |
| GET | `/admin/kyc-reverification` |
| PUT | `/admin/kyc/{expertId}/{type}` |
| GET | `/admin/kyc/{expertId}/{type}/file` |
| GET | `/admin/leaves` |
| PUT | `/admin/leaves/{id}` |
| GET | `/admin/ledger/trial-balance` |
| GET | `/admin/me` |
| POST | `/admin/me/password` |
| GET | `/admin/me/sessions` |
| DELETE | `/admin/me/sessions/{id}` |
| POST | `/admin/overtime-slots` |
| GET | `/admin/payouts` |
| PUT | `/admin/payouts/{id}` |
| POST | `/admin/payouts/{id}/approve` |
| POST | `/admin/pricing/preview` |
| GET | `/admin/records` |
| GET | `/admin/records/{name}` |
| GET | `/admin/reports/{name}` |
| GET | `/admin/safety-events` |
| POST | `/admin/safety-events/{id}/acknowledge` |
| GET | `/admin/safety-events/{id}/emergency-contacts` |
| POST | `/admin/safety-events/{id}/escalate` |
| POST | `/admin/safety-events/{id}/resolve` |
| POST | `/admin/security/reencrypt` |
| GET | `/admin/support/threads` |
| GET | `/admin/support/{customerId}/messages` |
| POST | `/admin/support/{customerId}/messages` |
| GET | `/admin/users/{id}` |
| PUT | `/admin/users/{id}/status` |
| GET | `/admin/zones` |
| PUT | `/admin/zones` |
| GET | `/admin/zones/lookup` |
| GET | `/admin/zones/{id}` |
| PUT | `/admin/zones/{id}/boundary` |
| POST | `/admin/zones/{id}/boundary/approve` |
| POST | `/auth/admin/login` |
| POST | `/auth/admin/logout` |
| POST | `/auth/admin/refresh` |
| POST | `/auth/admin/verify-otp` |

## Form fields and validation

**POST `/admin/accounts`**

| Field | Type | Rules |
|---|---|---|
| phone | string | required, min length 1 |
| email | string | required, max length 254 |
| password | string | required, max length 128 |
| role | string | required, `SUPER_ADMIN\|OPERATIONS\|FINANCE\|VERIFICATION\|SUPPORT\|MARKETING\|AUDITOR`, min length 1 |

**PUT `/admin/accounts/{id}`**

| Field | Type | Rules |
|---|---|---|
| role | string | `SUPER_ADMIN\|OPERATIONS\|FINANCE\|VERIFICATION\|SUPPORT\|MARKETING\|AUDITOR` |
| active | boolean |  |

**POST `/admin/accounts/{id}/reset-credentials`**

| Field | Type | Rules |
|---|---|---|
| password | string | required, max length 128 |

**POST `/admin/announcements`**

| Field | Type | Rules |
|---|---|---|
| kind | string | required, `^(info\|incentive)$` |
| title | string | required, max length 100 |
| body | string | required, max length 500 |

**POST `/admin/bookings/{id}/assign`**

| Field | Type | Rules |
|---|---|---|
| expertId | string (uuid) | required |

**POST `/admin/bookings/{id}/cancel`**

| Field | Type | Rules |
|---|---|---|
| reason | string | required, max length 200 |

**PUT `/admin/complaints/{id}`**

| Field | Type | Rules |
|---|---|---|
| upheld | boolean |  |
| resolution | string | required, max length 500 |
| refund | integer (int32) | min 0 |

**POST `/admin/config/drafts`**

| Field | Type | Rules |
|---|---|---|
| key | string | required, max length 80 |
| scope | object |  |
| value | string | max length 500 |
| effectiveFrom | string (date-time) |  |
| reason | string | max length 300 |

**POST `/admin/config/preview`**

| Field | Type | Rules |
|---|---|---|
| key | string | required, max length 80 |
| scope | object |  |
| value | string | max length 500 |
| effectiveFrom | string (date-time) |  |
| reason | string | max length 300 |

**POST `/admin/config/versions/{id}/approve`**

| Field | Type | Rules |
|---|---|---|
| note | string | max length 300 |
| appsAreReady | boolean |  |

**POST `/admin/config/versions/{id}/reject`**

| Field | Type | Rules |
|---|---|---|
| reason | string | required, max length 300 |

**POST `/admin/config/versions/{id}/rollback`**

| Field | Type | Rules |
|---|---|---|
| reason | string | required, max length 300 |

**PUT `/admin/coupons`**

| Field | Type | Rules |
|---|---|---|
| code | string | required, `[A-Za-z0-9]{3,20}`, min length 1 |
| percent | integer (int32) | min 1, max 100 |
| flat | integer (int32) | min 1, max 100000 |
| maxDiscount | integer (int32) | min 1, max 100000 |
| minService | integer (int32) | min 0, max 100000 |
| firstBookingOnly | boolean |  |
| perUserLimit | integer (int32) | min 1 |
| totalLimit | integer (int32) | min 1 |
| endsAt | string (date-time) |  |
| active | boolean |  |

**POST `/admin/experts/{id}/earnings`**

| Field | Type | Rules |
|---|---|---|
| type | string | required, `^(INCENTIVE\|REFERRAL\|TIP\|CASH_COLLECTED)$` |
| amount | integer (int32) | required, max 1000000 |

**PUT `/admin/experts/{id}/insurance`**

| Field | Type | Rules |
|---|---|---|
| kind | string | required, `^(HEALTH\|ACCIDENT)$` |
| policyNo | string | required, max length 40 |
| plan | string | required, max length 60 |
| cover | integer (int64) | required, max 100000000 |
| validTill | string (date) | required |

**PUT `/admin/experts/{id}/onboarding`**

| Field | Type | Rules |
|---|---|---|
| dateOfBirth | string (date) |  |
| addressProofVerified | boolean |  |
| livenessVerified | boolean |  |
| skillAssessed | boolean |  |
| trainingPassed | boolean |  |
| approved | boolean |  |

**POST `/admin/experts/{id}/payouts`**

| Field | Type | Rules |
|---|---|---|
| amount | integer (int32) | required, max 1000000 |

**PUT `/admin/experts/{id}/status`**

| Field | Type | Rules |
|---|---|---|
| status | string | required, `^(ACTIVE\|SUSPENDED)$` |

**PUT `/admin/experts/{id}/zones`**

| Field | Type | Rules |
|---|---|---|
| zoneIds | array | required |

**PUT `/admin/hospitals`**

| Field | Type | Rules |
|---|---|---|
| name | string | required, max length 100 |
| area | string | required, max length 80 |
| latitude | number (double) | min -90, max 90 |
| longitude | number (double) | min -180, max 180 |

**PUT `/admin/kyc/{expertId}/{type}`**

| Field | Type | Rules |
|---|---|---|
| status | string | required, `^(verified\|rejected)$` |
| reason | string | max length 200 |

**PUT `/admin/leaves/{id}`**

| Field | Type | Rules |
|---|---|---|
| approved | boolean | required |

**POST `/admin/me/password`**

| Field | Type | Rules |
|---|---|---|
| currentPassword | string | required, max length 128 |
| newPassword | string | required, max length 128 |

**POST `/admin/overtime-slots`**

| Field | Type | Rules |
|---|---|---|
| day | string (date) | required |
| startTime | string (time-local) | required |
| endTime | string (time-local) | required |
| pay | integer (int32) | required, max 100000 |
| capacity | integer (int32) | required, min 1, max 500 |

**PUT `/admin/payouts/{id}`**

| Field | Type | Rules |
|---|---|---|
| status | string | required, `^(paid\|failed)$` |

**POST `/admin/pricing/preview`**

| Field | Type | Rules |
|---|---|---|
| serviceTitle | string | required, max length 60 |
| kind | string | required, `INSTANT\|SCHEDULE` |
| minutes | integer (int32) | min 15, max 720 |
| startAt | string (date-time) |  |
| zoneId | string (uuid) |  |
| latitude | number (double) |  |
| longitude | number (double) |  |
| level | string | `SEED\|BLOOM\|SHINE\|STAR` |
| workerId | string (uuid) |  |
| discountPaise | integer (int64) | min 0, max 10000000 |
| changes | object |  |

**POST `/admin/support/{customerId}/messages`**

| Field | Type | Rules |
|---|---|---|
| body | string | required, max length 1000 |

**PUT `/admin/users/{id}/status`**

| Field | Type | Rules |
|---|---|---|
| status | string | required, `^(ACTIVE\|BLOCKED)$` |

**PUT `/admin/zones`**

| Field | Type | Rules |
|---|---|---|
| name | string | required, max length 60 |
| city | string | required, `[A-Za-z][A-Za-z .'-]{1,39}`, min length 1 |
| latitude | number (double) | min -90, max 90 |
| longitude | number (double) | min -180, max 180 |
| radiusKm | number (double) | min 0.1, max 50 |
| active | boolean |  |

**PUT `/admin/zones/{id}/boundary`**

| Field | Type | Rules |
|---|---|---|
| boundary | string | max length 100000 |

**POST `/auth/admin/login`**

| Field | Type | Rules |
|---|---|---|
| email | string | required, max length 254 |
| password | string | required, max length 128 |
| code | string | max length 6 |

**POST `/auth/admin/verify-otp`**

| Field | Type | Rules |
|---|---|---|
| phone | string | required, `^[6-9][0-9]{9}$`, min length 1 |
| otp | string | required, `^([0-9]{4}\|[0-9]{6})$`, min length 1 |

## Examples

### Who am I

`GET /admin/me`

Response `data`:
```json
{"id":"67635f8d-726e-403b-b4c4-c57e1b02d0e1","role":"SUPER_ADMIN","permissions":["accounts:read","accounts:write"]}
```

### Role matrix

`GET /admin/accounts/roles`

Response `data`:
```json
{"FINANCE":["bookings:read","config:read"],"...":"one entry per role"}
```

### My sessions

`GET /admin/me/sessions`

Response `data`:
```json
[{"id":"f4d05a09-75ac-4157-b367-e85593582d89","createdAt":"2026-12-08T10:24:09.756419Z","lastSeenAt":"2026-12-08T10:24:10.377369Z","expiresAt":"2026-12-08T22:24:09.755970Z"},{"id":"0fe23f53-4d9a-455d-966f-833e586d201e","createdAt":"2026-12-08T10:22:36.460430Z","lastSeenAt":"2026-12-08T10:22:36.719780Z","expiresAt":"2026-12-08T22:22:36.460161Z"}]
```

### Dashboard

`GET /admin/dashboard?from=2026-12-01&to=2026-12-08`

Response `data`:
```json
{"from":"2026-12-01","to":"2026-12-08","bookingsByStatus":[{"status":"CANCELLED","count":7792},{"status":"COMPLETED","count":105}],"newCustomers":439,"newWorkers":47,"now":{"workersOnline":0,"documentsInReview":0,"openComplaints":0,"openSafetyEvents":0,"openIncidents":0,"waitingForExpert":40,"complaintsPastEscalation":0,"safetyEventsPastEscalation":0,"lateArrivals":0,"workersBelowRating":0,"documentsExpiringSoon":0},"daily":[{"day":"2026-12-01","bookings":31,"completed":27,"cancelled":4}],"money":{"completedValue":15461.25,"platformFees":1050,"tax":866.25,"discounts":0,"workerPay":12600,"platformRevenue":1995},"payoutsWaiting":{"count":0,"amount":0}}
```

### Available lists

`GET /admin/records`

Response `data`:
```json
{"bookings":{"columns":["id","code"],"filters":["id","status"],"searchable":true,"dateFilter":true,"defaultSort":"-createdAt"},"...":"one entry per list"}
```

### One list

`GET /admin/records/bookings?size=1&status=CANCELLED`

Response `data`:
```json
{"items":[{"id":"da26bf66-4731-4053-9f79-4a017443fa54","code":"HC8760","kind":"INSTANT","status":"CANCELLED","service":"Cleaning","startAt":"2026-12-08T10:22:10.425348Z","minutes":60,"total":168.25,"discount":0,"customerId":"b60fcd17-b0f5-46f0-a80a-7ee72becc427","expertId":null,"createdAt":"2026-12-08T10:22:10.397798Z"}],"page":0,"size":1,"total":17762,"totalPages":17762}
```

### Customer overview

`GET /admin/users/{id}`

Response `data`:
```json
{"id":"05bb7039-c7f2-45e9-bf62-f12a2db9992a","name":"Customer 16060","phone":"******6060","status":"ACTIVE","createdAt":"2026-12-08T09:31:56.272600Z","wallet":null,"bookingsByStatus":[{"status":"COMPLETED","count":5}],"recentBookings":[{"id":"8359a6a2-4b21-44c5-b838-0395f9bd182d","code":"P36059","status":"COMPLETED","service":"Cleaning","total":147.25,"createdAt":"2026-09-15T08:32:56.272600Z"},{"id":"3a5bf65b-a135-40da-bab3-a42c5269802d","code":"P76059","status":"COMPLETED","service":"Cleaning","total":147.25,"createdAt":"2026-07-09T13:52:56.272600Z"}],"complaints":0}
```

### Worker overview

`GET /admin/experts/{id}`

Response `data`:
```json
{"id":"237f747b-cc47-4d31-9320-a4bf6be4c17f","code":"P1825","name":"Worker 1825","phone":"******1825","area":null,"status":"ACTIVE","online":false,"createdAt":"2026-12-08T09:31:56.272600Z","coins":0,"level":"SEED","documents":[],"zones":[],"completedVisits":50}
```

### Booking money

`GET /admin/bookings/{id}/money`

Response `data`:
```json
{"price":{"listPaise":14900,"surchargePaise":0,"discountPaise":0,"servicePaise":14900,"platformFeePaise":1000,"travelPaise":0,"taxPaise":925,"totalPaise":16825,"taxMode":"EXCLUSIVE","serviceTaxBp":500,"feeTaxBp":1800,"gatewayExpenseBp":0},"configVersions":[]}
```

`extraPaise` (added in Step 8) is the paid extra time, charged on top of `price.totalPaise` without tax. Once a worker is assigned, `revenue` counts it, and its worker pay, the same way the ledger does, so `revenue.grossPaise` equals the booking's PLATFORM_REVENUE ledger entry.

### Report

`GET /admin/reports/reconciliation`

Response `data`:
```json
[{"check":"Ledger debits equal credits (all time)","mismatches":0,"ok":true},{"check":"Gateway payments without a ledger entry","mismatches":1829,"ok":false}]
```

### Pricing preview

`POST /admin/pricing/preview`

Request:
```json
{"serviceTitle":"Cleaning","kind":"INSTANT","minutes":60,"startAt":"2027-01-06T06:30:00Z","discountPaise":0,"changes":{"pay.model":"PLATFORM_PERCENT","pay.platform-commission-bp":"2000","pricing.gateway-expense-bp":"200"}}
```

Response `data`:
```json
{"current":{"customerTotalPaise":16825,"servicePricePaise":14900,"originalPricePaise":29900,"discountPaise":0,"platformFeePaise":1000,"travelPaise":0,"taxPaise":925,"platformCommissionPaise":2900,"workerEarningsPaise":12000,"gatewayExpensePaise":0,"platformGrossRevenuePaise":3900,"platformNetEstimatePaise":3900,"taxMode":"EXCLUSIVE","payModel":"LEVEL_RATE","level":"SEED","city":null,"category":"Cleaning"},"proposed":{"customerTotalPaise":16825,"servicePricePaise":14900,"originalPricePaise":29900,"discountPaise":0,"platformFeePaise":1000,"travelPaise":0,"taxPaise":925,"platformCommissionPaise":2980,"workerEarningsPaise":11920,"gatewayExpensePaise":337,"platformGrossRevenuePaise":3980,"platformNetEstimatePaise":3643,"taxMode":"EXCLUSIVE","payModel":"PLATFORM_PERCENT","level":"SEED","city":null,"category":"Cleaning"},"warnings":["pay.model (PARTIAL): The worker app shows a rate card","pricing.gateway-expense-bp (PARTIAL): An estimate for previews and reports; no gateway is connected"],"saved":false}
```

### One setting

`GET /admin/config/settings/{key}`

Response `data`:
```json
{"key":"pricing.platform-fee-paise","module":"pricing","type":"integer","rule":"whole number from 0 to 10000000","value":"1000","version":null,"shippedValue":"1000","scopes":["CITY","ZONE"],"needsSecondApprover":true,"needsAppsReady":false,"status":"FULL","statusNote":null,"canPropose":true,"canApprove":true}
```

### Check a change

`POST /admin/config/preview`

Request:
```json
{"key":"pricing.platform-fee-paise","scope":{"city":"Thane"},"value":"1500","reason":"Example change"}
```

Response `data`:
```json
{"key":"pricing.platform-fee-paise","scope":{"city":"Thane","zone":null,"category":null,"service":null,"level":null,"worker":null},"currentValue":"1500","proposedValue":"1500","effectiveFrom":"2026-12-08T10:24:10.744991500Z","valid":true,"problem":null,"needsSecondApprover":true,"needsAppsReady":false,"status":"FULL","statusNote":null}
```

### Create a draft

`POST /admin/config/drafts`

Request:
```json
{"key":"pricing.platform-fee-paise","scope":{"city":"Thane"},"value":"1500","reason":"Example change"}
```

Response `data`:
```json
{"id":"fd84f4ef-615a-4ebe-8920-8a3f1aac5990","version":6,"key":"pricing.platform-fee-paise","scope":{"city":"Thane","zone":null,"category":null,"service":null,"level":null,"worker":null},"state":"DRAFT","newValue":"1500","oldValue":null,"currentValue":"1500","sensitive":true,"reason":"Example change","note":null,"changedBy":"67635f8d-726e-403b-b4c4-c57e1b02d0e1","approvedBy":null,"effectiveFrom":null,"createdAt":"2026-12-08T10:24:10.756669Z","submittedAt":null,"decidedAt":null,"rollbackOf":null}
```

### Submit

`POST /admin/config/versions/{id}/submit`

Response `data`:
```json
{"id":"fd84f4ef-615a-4ebe-8920-8a3f1aac5990","version":6,"key":"pricing.platform-fee-paise","scope":{"city":"Thane","zone":null,"category":null,"service":null,"level":null,"worker":null},"state":"PENDING_APPROVAL","newValue":"1500","oldValue":null,"currentValue":"1500","sensitive":true,"reason":"Example change","note":null,"changedBy":"67635f8d-726e-403b-b4c4-c57e1b02d0e1","approvedBy":null,"effectiveFrom":null,"createdAt":"2026-12-08T10:24:10.756669Z","submittedAt":"2026-12-08T10:24:10.764433Z","decidedAt":null,"rollbackOf":null}
```

### Approve (a second administrator)

`POST /admin/config/versions/{id}/approve`

Request:
```json
{"note":"Agreed"}
```

Response `data`:
```json
{"id":"fd84f4ef-615a-4ebe-8920-8a3f1aac5990","version":6,"key":"pricing.platform-fee-paise","scope":{"city":"Thane","zone":null,"category":null,"service":null,"level":null,"worker":null},"state":"ACTIVE","newValue":"1500","oldValue":"1500","currentValue":"1500","sensitive":true,"reason":"Example change","note":"Agreed","changedBy":"67635f8d-726e-403b-b4c4-c57e1b02d0e1","approvedBy":"884ffbf5-0da2-4b3f-bbf1-86cf90cc210b","effectiveFrom":"2026-12-08T10:24:10.772448Z","createdAt":"2026-12-08T10:24:10.756669Z","submittedAt":"2026-12-08T10:24:10.764433Z","decidedAt":"2026-12-08T10:24:10.772448Z","rollbackOf":null}
```

### History of a setting

`GET /admin/config/settings/{key}/history?city=`

Response `data`:
```json
[{"id":"fd84f4ef-615a-4ebe-8920-8a3f1aac5990","version":6,"state":"ACTIVE","newValue":"1500","oldValue":"1500","reason":"Example change","changedBy":"67635f8d-726e-403b-b4c4-c57e1b02d0e1","approvedBy":"884ffbf5-0da2-4b3f-bbf1-86cf90cc210b","note":"Agreed","effectiveFrom":"2026-12-08T10:24:10.772448Z","createdAt":"2026-12-08T10:24:10.756669Z","submittedAt":"2026-12-08T10:24:10.764433Z","decidedAt":"2026-12-08T10:24:10.772448Z","rollbackOf":null},{"id":"420b3fef-2810-4741-b749-5693bf157820","version":3,"state":"WITHDRAWN","newValue":"1500","oldValue":null,"reason":"Example change","changedBy":"67635f8d-726e-403b-b4c4-c57e1b02d0e1","approvedBy":null,"note":null,"effectiveFrom":null,"createdAt":"2026-12-08T09:33:23.536221Z","submittedAt":null,"decidedAt":null,"rollbackOf":null}]
```

### Roll back

`POST /admin/config/versions/{id}/rollback`

Request:
```json
{"reason":"Example rollback"}
```

Response `data`:
```json
{"id":"73769dd4-e24c-4db6-8dfa-47cca23fac01","version":7,"key":"pricing.platform-fee-paise","scope":{"city":"Thane","zone":null,"category":null,"service":null,"level":null,"worker":null},"state":"DRAFT","newValue":"1500","oldValue":null,"currentValue":"1500","sensitive":true,"reason":"Example rollback","note":null,"changedBy":"67635f8d-726e-403b-b4c4-c57e1b02d0e1","approvedBy":null,"effectiveFrom":null,"createdAt":"2026-12-08T10:24:10.850896Z","submittedAt":null,"decidedAt":null,"rollbackOf":"fd84f4ef-615a-4ebe-8920-8a3f1aac5990"}
```

### Reject

`POST /admin/config/versions/{id}/reject`

Request:
```json
{"reason":"Example"}
```

Response `data`:
```json
{"id":"73769dd4-e24c-4db6-8dfa-47cca23fac01","version":7,"key":"pricing.platform-fee-paise","scope":{"city":"Thane","zone":null,"category":null,"service":null,"level":null,"worker":null},"state":"REJECTED","newValue":"1500","oldValue":null,"currentValue":"1500","sensitive":true,"reason":"Example rollback","note":"Example","changedBy":"67635f8d-726e-403b-b4c4-c57e1b02d0e1","approvedBy":"884ffbf5-0da2-4b3f-bbf1-86cf90cc210b","effectiveFrom":null,"createdAt":"2026-12-08T10:24:10.850896Z","submittedAt":"2026-12-08T10:24:10.867904Z","decidedAt":"2026-12-08T10:24:10.884511Z","rollbackOf":"fd84f4ef-615a-4ebe-8920-8a3f1aac5990"}
```

### Withdraw

`POST /admin/config/versions/{id}/withdraw`

Response `data`:
```json
{"id":"5988fd1c-ab7c-4fcc-a043-84085ea23b26","version":8,"key":"pricing.platform-fee-paise","scope":{"city":"Thane","zone":null,"category":null,"service":null,"level":null,"worker":null},"state":"WITHDRAWN","newValue":"1500","oldValue":null,"currentValue":"1500","sensitive":true,"reason":"Example change","note":null,"changedBy":"67635f8d-726e-403b-b4c4-c57e1b02d0e1","approvedBy":null,"effectiveFrom":null,"createdAt":"2026-12-08T10:24:10.898294Z","submittedAt":null,"decidedAt":null,"rollbackOf":null}
```

### One version

`GET /admin/config/versions/{id}`

Response `data`:
```json
{"id":"fd84f4ef-615a-4ebe-8920-8a3f1aac5990","version":6,"key":"pricing.platform-fee-paise","scope":{"city":"Thane","zone":null,"category":null,"service":null,"level":null,"worker":null},"state":"ACTIVE","newValue":"1500","oldValue":"1500","currentValue":"1500","sensitive":true,"reason":"Example change","note":"Agreed","changedBy":"67635f8d-726e-403b-b4c4-c57e1b02d0e1","approvedBy":"884ffbf5-0da2-4b3f-bbf1-86cf90cc210b","effectiveFrom":"2026-12-08T10:24:10.772448Z","createdAt":"2026-12-08T10:24:10.756669Z","submittedAt":"2026-12-08T10:24:10.764433Z","decidedAt":"2026-12-08T10:24:10.772448Z","rollbackOf":null}
```

### Draw a zone boundary

`PUT /admin/zones/{id}/boundary`

Request:
```json
{"boundary":"{\"type\":\"Polygon\",\"coordinates\":[[[73.8,18.5],[73.9,18.5],[73.9,18.56],[73.8,18.56],[73.8,18.5]]]}"}
```

Response `data`:
```json
{"id":"e8d57ee2-c9e3-4c41-9dd2-070eb6ff17fa","name":"Example 5aad7f","city":"Pune","latitude":18.52,"longitude":73.85,"radiusKm":3,"active":false,"boundaryStatus":"PROVISIONAL","boundary":"{\"type\":\"Polygon\",\"coordinates\":[[[73.8,18.5],[73.9,18.5],[73.9,18.56],[73.8,18.56],[73.8,18.5]]]}"}
```

### Approve the boundary

`POST /admin/zones/{id}/boundary/approve`

Response `data`:
```json
{"id":"e8d57ee2-c9e3-4c41-9dd2-070eb6ff17fa","name":"Example 5aad7f","city":"Pune","latitude":18.52,"longitude":73.85,"radiusKm":3,"active":false,"boundaryStatus":"APPROVED","boundary":"{\"type\":\"Polygon\",\"coordinates\":[[[73.8,18.5],[73.9,18.5],[73.9,18.56],[73.8,18.56],[73.8,18.5]]]}"}
```

### Which zone is this

`GET /admin/zones/lookup?latitude=19.07&longitude=72.87`

Response `data`:
```json
{"zone":{"id":"ff655dbe-9c29-4fdc-b6b2-124fc9742dbe","city":"Mumbai","latitude":19.076,"longitude":72.8777},"serviceable":true,"engine":"APPLICATION"}
```

### Change another admin

`PUT /admin/accounts/{id}`

Request:
```json
{"role":"FINANCE","active":true}
```

Response `data`:
```json
null
```
