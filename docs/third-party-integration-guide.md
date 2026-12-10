# Third-party integration guide

No provider account has been bought or configured, and **no live integration has been tested**.
Adding an API key is not enough for any of these: each needs the work listed under "Still to build".
Costs, eligibility and API details change; confirm them with each provider before signing up.

## How adapters are chosen

| Seam | Interface | Setting | Today |
|---|---|---|---|
| SMS / login OTP | `modules/auth/service/SmsSender` | `app.sms.provider` = `log`, `http`, `none` | `log` in dev; `log` is refused in prod |
| Payments and refunds | `modules/payment/service/PaymentGateway` | `platform.payments.provider` = `sandbox`, `none` | `sandbox` in dev; refused in prod |
| Push, WhatsApp, calling, payouts | `common/provider/Providers` | `providers.<push\|whatsapp\|calling\|payout>` = `local`, `none` | `local` adapters only simulate; refused in prod and staging |
| Bank and KYC verification | `Providers.BankVerification`, `Providers.Kyc` | none yet | always `PENDING`; an administrator decides |
| Maps | `Providers.Maps` | none yet | straight-line distance (real), travel time (estimate, flagged `simulated`) |
| Document storage | `common/storage/FileStore` (a class, not yet an interface) | `platform.data.storage-dir` | encrypted local disk |
| Background jobs | Spring `@Scheduled` plus database rows | `platform.maintenance-interval`, `platform.outbox-interval` | local |

To add a provider: implement the interface, expose it as a bean (the defaults in `config/ProviderConfig`
step aside through `@ConditionalOnMissingBean`), select it with a setting, keep credentials in
environment variables, set connect and read timeouts on `RestClient`, and add tests against the
provider's sandbox. The names of environment variables below are proposals; only the SMS relay and
payment webhook ones are read by the code today.

## Providers

### MSG91: login OTP and transactional SMS
- **Account and verification:** business account; DLT registration of the company, sender ID and every message template (required in India).
- **Credentials:** `MSG91_AUTH_KEY`, `MSG91_SENDER_ID`, `MSG91_OTP_TEMPLATE_ID`. Existing generic relay: `SMS_PROVIDER=http`, `SMS_HTTP_URL`, `SMS_HTTP_TOKEN`.
- **Webhook:** delivery reports (optional); no endpoint yet.
- **State:** OTP generation, expiry, limits and lockout are done. No MSG91 adapter.
- **Still to build:** `Msg91SmsSender` from their current API documentation; delivery-failure handling. The apps also need six OTP boxes before production (see business-rules.md).
- **Tests:** template mismatch, provider timeout, rate limit, no OTP in logs or responses.
- **Security:** key only on the server. **Cost:** per message plus DLT fees; verify.

### Razorpay: customer payments and refunds
- **Account and verification:** business KYC, bank account, website or app review, UPI enabled.
- **Credentials:** `RAZORPAY_KEY_ID`, `RAZORPAY_KEY_SECRET`, `PAYMENTS_WEBHOOK_SECRET`.
- **Webhook:** `POST /api/v1/payments/webhook` exists with HMAC and replay protection, but it expects this project's own `timestamp.body` signature and event shape. **It will not accept Razorpay events as it is.**
- **State:** orders, statuses, duplicate-callback protection, refunds, ledger entries: done and tested with the sandbox.
- **Still to build:** `RazorpayPaymentGateway`, Razorpay signature verification and event mapping, status reconciliation for missed webhooks, and the checkout SDK in the app (frontend).
- **Sandbox:** test keys; replay success, failure, pending, duplicate and late events. **Cost:** per transaction; verify.

### Razorpay Route and payouts: marketplace settlement
- **Eligibility:** Route and payout products need separate approval; linked-account KYC for every worker may apply.
- **Credentials:** `RAZORPAY_PAYOUT_ACCOUNT`, plus the keys above.
- **State:** earnings, payout records, maker-checker, 24 hour hold after an account change, ledger: done. Transfers are manual.
- **Still to build:** `Providers.Payout` adapter, call it after approval with the payout id as idempotency key, a status webhook, automatic 15-day batches.
- **Needs first:** professional review of tax (GST, TDS) and settlement structure.

### Razorpay or Cashfree: bank account verification
- **Credentials:** `BANK_VERIFY_KEY`, `BANK_VERIFY_SECRET`.
- **State:** `payout_accounts.verification_status` stays `PENDING`.
- **Still to build:** adapter and result callback; block payouts to unverified accounts once it exists.

### IDfy: KYC and background checks
- **Account:** commercial agreement; consent text for each check.
- **Credentials:** `IDFY_ACCOUNT_ID`, `IDFY_API_KEY`. **Webhook:** result callback, to be added.
- **State:** document upload and manual review are done.
- **Still to build:** adapter, callback with signature check, liveness capture in the app (frontend), annual re-verification job.
- **Security:** Aadhaar handling has legal limits (masking, storage); get advice before launch.

### Google Maps Platform
- **Account:** Google Cloud billing. **Credentials:** `GOOGLE_MAPS_SERVER_KEY` (restricted by API and IP); separate restricted keys for the apps.
- **Still to build:** `Providers.Maps` adapter (Routes), address search in the apps (frontend), result caching.
- **Cost:** per request with free tiers that change; set quotas.

### Firebase Cloud Messaging
- **Credentials:** service account (`GOOGLE_APPLICATION_CREDENTIALS`).
- **State:** notification history, device-token endpoints, outbox with retry and de-duplication: done.
- **Still to build:** `Providers.Push` adapter that sends to the user's `device_tokens` and removes dead tokens; Firebase SDK and token registration in the apps (frontend).
- **Note:** the outbox calls the provider inside its database transaction; move the call outside before a real network provider.

### Exotel: masked calling
- **Account:** business KYC; a virtual number.
- **Credentials:** `EXOTEL_SID`, `EXOTEL_API_KEY`, `EXOTEL_API_TOKEN`, `EXOTEL_VIRTUAL_NUMBER`.
- **State:** `POST /api/v1/safety/bookings/{id}/call` checks that both people are on a live visit.
- **Still to build:** adapter, call-status callback, call metadata table with 90 day retention. Recording stays off.

### MSG91 WhatsApp Business API
- **Needs:** verified Meta business, approved templates, opt-in consent.
- **State:** interface only; nothing queues WhatsApp messages yet.

### Google Cloud Storage, Cloud Tasks, Cloud Scheduler
- **State:** local disk, database outbox and in-process schedules.
- **Still to build:** turn `FileStore` into an interface with a GCS version (private bucket, existing files migrated); move schedules to authenticated HTTP triggers so Cloud Run can scale to several instances. Chat delivery also needs a shared channel across instances.
