# Data model

Generated from the Flyway migrations in `backend/src/main/resources/db/migration/`.
10 migrations, 48 tables.

| Migration | Tables created |
|---|---|
| `V1__baseline.sql` | (columns or data only) |
| `V2__auth_users.sql` | `users`, `otp_challenges`, `refresh_tokens`, `auth_rate_limits` |
| `V3__catalog_categories.sql` | `service_categories` |
| `V4__seed_categories.sql` | (columns or data only) |
| `V5__identity_profiles_addresses.sql` | `addresses`, `stored_files`, `audit_log`, `idempotency_keys` |
| `V6__catalog_content.sql` | `extra_services`, `booking_options`, `task_groups`, `offers`, `faqs`, `support_messages` |
| `V7__seed_content.sql` | (columns or data only) |
| `V8__experts.sql` | `experts`, `expert_skills`, `kyc_documents`, `favourite_experts` |
| `V9__bookings_payments_wallet.sql` | `bookings`, `booking_status_history`, `job_offers`, `booking_ratings`, `customer_ratings`, `wallets`, `wallet_entries`, `payments`, `refunds`, `payment_events` |
| `V10__expert_work.sql` | `payout_accounts`, `earning_entries`, `payouts`, `coin_entries`, `attendance`, `leaves`, `overtime_slots`, `overtime_claims`, `safety_events`, `shop_items`, `shop_orders`, `courses`, `course_progress`, `expert_referrals`, `nominees`, `insurance_policies`, `hospitals`, `announcements`, `stories` |

## Conventions

- Money is stored as integer paise; the API converts to rupees.
- Timestamps are `timestamptz`; calendar rules use Asia/Kolkata.
- Integrity is enforced in the database where possible: foreign keys, check constraints, and partial
  unique indexes (one live job per expert, one pending offer per booking, one successful booking payment).
- Concurrency uses row locks (`FOR UPDATE`, `SKIP LOCKED`) inside transactions.
- `audit_log` is append-only; `booking_status_history` records every status change.
