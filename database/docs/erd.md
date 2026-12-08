# Database ERD

Generated from the schema after Flyway V1 to V13 (75 tables). Regenerate after a new migration.

## Relationships

```mermaid
erDiagram
    users ||--o{ refresh_tokens : "user_id"
    users ||--o{ addresses : "user_id"
    users ||--o{ stored_files : "owner_user_id"
    users ||--o{ idempotency_keys : "user_id"
    users ||--o{ support_messages : "user_id"
    users ||--o{ experts : "user_id"
    experts ||--o{ expert_skills : "expert_id"
    users ||--o{ kyc_documents : "reviewed_by"
    stored_files ||--o{ kyc_documents : "file_id"
    experts ||--o{ kyc_documents : "expert_id"
    users ||--o{ favourite_experts : "customer_id"
    experts ||--o{ favourite_experts : "expert_id"
    users ||--o{ bookings : "customer_id"
    stored_files ||--o{ bookings : "after_photo_id"
    stored_files ||--o{ bookings : "before_photo_id"
    experts ||--o{ bookings : "expert_id"
    experts ||--o{ bookings : "preferred_expert_id"
    bookings ||--o{ booking_status_history : "booking_id"
    experts ||--o{ job_offers : "expert_id"
    bookings ||--o{ job_offers : "booking_id"
    bookings ||--o{ booking_ratings : "booking_id"
    bookings ||--o{ customer_ratings : "booking_id"
    users ||--o{ wallets : "user_id"
    bookings ||--o{ wallet_entries : "booking_id"
    wallets ||--o{ wallet_entries : "user_id"
    users ||--o{ payments : "user_id"
    bookings ||--o{ payments : "booking_id"
    users ||--o{ refunds : "user_id"
    bookings ||--o{ refunds : "booking_id"
    payments ||--o{ refunds : "payment_id"
    experts ||--o{ payout_accounts : "expert_id"
    experts ||--o{ earning_entries : "expert_id"
    bookings ||--o{ earning_entries : "booking_id"
    users ||--o{ payouts : "approved_by"
    users ||--o{ payouts : "created_by"
    experts ||--o{ payouts : "expert_id"
    experts ||--o{ coin_entries : "expert_id"
    bookings ||--o{ coin_entries : "booking_id"
    experts ||--o{ attendance : "expert_id"
    experts ||--o{ leaves : "expert_id"
    experts ||--o{ overtime_claims : "expert_id"
    overtime_slots ||--o{ overtime_claims : "slot_id"
    experts ||--o{ safety_events : "expert_id"
    bookings ||--o{ safety_events : "booking_id"
    experts ||--o{ shop_orders : "expert_id"
    shop_items ||--o{ shop_orders : "item_id"
    experts ||--o{ course_progress : "expert_id"
    courses ||--o{ course_progress : "course_id"
    experts ||--o{ expert_referrals : "expert_id"
    experts ||--o{ nominees : "expert_id"
    experts ||--o{ insurance_policies : "expert_id"
    users ||--o{ admin_accounts : "user_id"
    admin_accounts ||--o{ admin_sessions : "user_id"
    bookings ||--o{ ledger_journals : "booking_id"
    ledger_journals ||--o{ ledger_lines : "journal_id"
    users ||--o{ notifications : "user_id"
    bookings ||--o{ notifications : "booking_id"
    notifications ||--o{ notification_outbox : "notification_id"
    users ||--o{ device_tokens : "user_id"
    users ||--o{ emergency_contacts : "user_id"
    users ||--o{ user_blocks : "blocked_id"
    users ||--o{ user_blocks : "blocker_id"
    users ||--o{ complaints : "resolved_by"
    users ||--o{ complaints : "user_id"
    bookings ||--o{ complaints : "booking_id"
    users ||--o{ consents : "user_id"
    experts ||--o{ expert_zones : "expert_id"
    service_zones ||--o{ expert_zones : "zone_id"
    users ||--o{ zone_waitlist : "user_id"
    experts ||--o{ location_history : "expert_id"
    bookings ||--o{ location_history : "booking_id"
    users ||--o{ chat_messages : "sender_id"
    bookings ||--o{ chat_messages : "booking_id"
    users ||--o{ coupon_redemptions : "user_id"
    bookings ||--o{ coupon_redemptions : "booking_id"
    coupons ||--o{ coupon_redemptions : "coupon_code"
    bookings ||--o{ receipts : "booking_id"
    users ||--o{ booking_incidents : "reported_by"
    users ||--o{ booking_incidents : "resolved_by"
    experts ||--o{ booking_incidents : "expert_id"
    bookings ||--o{ booking_incidents : "booking_id"
    users ||--o{ trip_shares : "created_by"
    bookings ||--o{ trip_shares : "booking_id"
    users ||--o{ expert_onboarding : "approved_by"
    experts ||--o{ expert_onboarding : "expert_id"
    users ||--o{ expert_references : "verified_by"
    experts ||--o{ expert_references : "expert_id"
    users ||--o{ notification_preferences : "user_id"
    users ||--o{ account_deletions : "user_id"
    users ||--o{ incident_evidence : "submitted_by"
    stored_files ||--o{ incident_evidence : "file_id"
    booking_incidents ||--o{ incident_evidence : "incident_id"
    users ||--o{ sms_outbox : "created_by"
```

## Tables

| Table | Columns (PK in bold) |
|---|---|
| `account_deletions` | **user_id** uuid, deleted_at timestamptz, retained text |
| `addresses` | **id** uuid, user_id uuid, label varchar, line1 varchar, line2 varchar, latitude float8, longitude float8, selected bool, deleted_at timestamptz, created_at timestamptz, updated_at timestamptz |
| `admin_accounts` | **user_id** uuid, email varchar, password_hash varchar, admin_role varchar, totp_secret text, totp_enabled bool, last_totp_step int8, failed_attempts int4, locked_until timestamptz, active bool, created_at timestamptz |
| `admin_sessions` | **id** uuid, user_id uuid, refresh_hash varchar, last_seen_at timestamptz, expires_at timestamptz, revoked_at timestamptz, created_at timestamptz |
| `announcements` | **id** uuid, kind varchar, title varchar, body varchar, published_at timestamptz, active bool |
| `attendance` | **expert_id** uuid, **day** date, present bool, updated_at timestamptz |
| `audit_log` | **id** int8, actor_id uuid, action varchar, entity_type varchar, entity_id varchar, detail varchar, created_at timestamptz |
| `auth_rate_limits` | **rl_key** varchar, **window_start** timestamptz, hits int4 |
| `booking_incidents` | **id** uuid, booking_id uuid, expert_id uuid, kind varchar, reported_by uuid, note varchar, resolved_by uuid, resolved_at timestamptz, created_at timestamptz |
| `booking_options` | **kind** varchar, **minutes** int4, price_paise int4, original_price_paise int4, active bool |
| `booking_ratings` | **booking_id** uuid, stars int2, extra_star bool, created_at timestamptz |
| `booking_status_history` | **id** int8, booking_id uuid, status varchar, actor_id uuid, created_at timestamptz |
| `bookings` | **id** uuid, code varchar, customer_id uuid, service_title varchar, kind varchar, status varchar, start_at timestamptz, minutes int4, service_paise int4, original_paise int4, platform_fee_paise int4, tax_paise int4, total_paise int4, address_label varchar, address_line1 varchar, address_line2 varchar, latitude float8, longitude float8, preferred_expert_id uuid, expert_id uuid, eta_minutes int4, check_in_code varchar, check_out_code varchar, paid_with varchar, extra_minutes int4, extra_paise int4, expert_pay_paise int4, done_tasks _text, before_photo_id uuid, after_photo_id uuid, assigned_at timestamptz, arrived_at timestamptz, started_at timestamptz, completed_at timestamptz, cancelled_at timestamptz, cancel_fee_paise int4, refund_paise int4, created_at timestamptz, updated_at timestamptz, reschedule_count int2, discount_paise int4 |
| `chat_messages` | **id** int8, booking_id uuid, sender_id uuid, body varchar, created_at timestamptz |
| `coin_entries` | **id** uuid, expert_id uuid, source varchar, coins int4, earned_on date, booking_id uuid, created_at timestamptz |
| `complaints` | **id** uuid, booking_id uuid, user_id uuid, category varchar, description varchar, status varchar, resolution varchar, resolved_by uuid, resolved_at timestamptz, created_at timestamptz |
| `consents` | **user_id** uuid, **document** varchar, **version** varchar, accepted_at timestamptz |
| `coupon_redemptions` | **booking_id** uuid, coupon_code varchar, user_id uuid, discount_paise int4, created_at timestamptz |
| `coupons` | **code** varchar, percent int2, flat_paise int4, max_discount_paise int4, min_service_paise int4, first_booking_only bool, per_user_limit int4, total_limit int4, starts_at timestamptz, ends_at timestamptz, active bool |
| `course_progress` | **expert_id** uuid, **course_id** varchar, lessons_done int4 |
| `courses` | **id** varchar, title varchar, minutes int4, lessons _text, display_order int4 |
| `customer_ratings` | **booking_id** uuid, stars int2, created_at timestamptz |
| `device_tokens` | **token** varchar, user_id uuid, platform varchar, updated_at timestamptz |
| `earning_entries` | **id** uuid, expert_id uuid, type varchar, amount_paise int4, booking_id uuid, occurred_on date, payout_id uuid, created_at timestamptz |
| `emergency_contacts` | **id** uuid, user_id uuid, name varchar, phone_e164 varchar, relation varchar, created_at timestamptz, name_enc text, phone_enc text, relation_enc text |
| `expert_onboarding` | **expert_id** uuid, date_of_birth date, address_proof_verified_at timestamptz, liveness_verified_at timestamptz, skill_assessed_at timestamptz, training_passed_at timestamptz, approved_at timestamptz, approved_by uuid, updated_at timestamptz, date_of_birth_enc text |
| `expert_references` | **id** uuid, expert_id uuid, name varchar, phone_e164 varchar, relation varchar, verified_at timestamptz, verified_by uuid, created_at timestamptz, name_enc text, phone_enc text, relation_enc text |
| `expert_referrals` | **id** uuid, expert_id uuid, name varchar, phone_e164 varchar, status varchar, created_at timestamptz |
| `expert_skills` | **expert_id** uuid, **skill** varchar |
| `expert_zones` | **expert_id** uuid, **zone_id** uuid |
| `experts` | **user_id** uuid, code varchar, area varchar, language varchar, status varchar, online bool, latitude float8, longitude float8, location_at timestamptz, profile_completed_at timestamptz, created_at timestamptz, updated_at timestamptz |
| `extra_services` | **id** uuid, title varchar, tagline varchar, price_paise int4, display_order int4, active bool |
| `faqs` | **id** uuid, category varchar, question varchar, answer varchar, action varchar, display_order int4, active bool |
| `favourite_experts` | **customer_id** uuid, **expert_id** uuid, created_at timestamptz |
| `hospitals` | **id** uuid, name varchar, area varchar, latitude float8, longitude float8, active bool |
| `idempotency_keys` | **user_id** uuid, **scope** varchar, **idem_key** varchar, request_hash varchar, response text, created_at timestamptz |
| `incident_evidence` | **id** uuid, incident_id uuid, submitted_by uuid, kind varchar, file_id uuid, details_enc text, sha256 varchar, created_at timestamptz |
| `insurance_policies` | **expert_id** uuid, **kind** varchar, policy_no varchar, plan_name varchar, cover_paise int8, valid_till date |
| `job_offers` | **id** uuid, booking_id uuid, expert_id uuid, status varchar, pay_paise int4, expires_at timestamptz, created_at timestamptz |
| `kyc_documents` | **expert_id** uuid, **doc_type** varchar, status varchar, file_id uuid, rejection_reason varchar, reviewed_by uuid, reviewed_at timestamptz, updated_at timestamptz |
| `leaves` | **id** uuid, expert_id uuid, from_date date, to_date date, reason varchar, status varchar, created_at timestamptz |
| `ledger_journals` | **id** uuid, event_type varchar, event_key varchar, booking_id uuid, created_at timestamptz |
| `ledger_lines` | **id** int8, journal_id uuid, account varchar, party_id uuid, debit_paise int8, credit_paise int8 |
| `location_history` | **id** int8, expert_id uuid, booking_id uuid, latitude float8, longitude float8, recorded_at timestamptz |
| `nominees` | **expert_id** uuid, name varchar, relation varchar, updated_at timestamptz, name_enc text |
| `notification_outbox` | **id** uuid, notification_id uuid, channel varchar, status varchar, attempts int4, next_attempt_at timestamptz, last_error varchar, sent_at timestamptz |
| `notification_preferences` | **user_id** uuid, language varchar, marketing bool, updated_at timestamptz |
| `notifications` | **id** uuid, user_id uuid, type varchar, title varchar, body varchar, booking_id uuid, dedupe_key varchar, read_at timestamptz, created_at timestamptz |
| `offers` | **code** varchar, title varchar, detail varchar, display_order int4, active bool |
| `otp_challenges` | **id** uuid, phone_e164 varchar, code_hash varchar, expires_at timestamptz, attempts int4, max_attempts int4, status varchar, created_at timestamptz, updated_at timestamptz, locked_at timestamptz |
| `overtime_claims` | **slot_id** uuid, **expert_id** uuid, created_at timestamptz |
| `overtime_slots` | **id** uuid, day date, start_time time, end_time time, pay_paise int4, capacity int4, created_at timestamptz |
| `payment_events` | **event_id** varchar, created_at timestamptz |
| `payments` | **id** uuid, user_id uuid, purpose varchar, booking_id uuid, extend_minutes int4, amount_paise int4, method varchar, method_label varchar, status varchar, provider varchar, provider_ref varchar, created_at timestamptz, updated_at timestamptz |
| `payout_accounts` | **expert_id** uuid, kind varchar, masked varchar, secret text, updated_at timestamptz, verification_status varchar, hold_until timestamptz |
| `payouts` | **id** uuid, expert_id uuid, amount_paise int4, kind varchar, status varchar, paid_on date, created_at timestamptz, updated_at timestamptz, created_by uuid, approved_by uuid, approved_at timestamptz |
| `receipts` | **booking_id** uuid, number varchar, snapshot text, issued_at timestamptz |
| `refresh_tokens` | **id** uuid, user_id uuid, family_id uuid, token_hash varchar, expires_at timestamptz, revoked_at timestamptz, replaced_by_id uuid, created_at timestamptz, updated_at timestamptz, audience varchar |
| `refunds` | **id** uuid, user_id uuid, booking_id uuid, payment_id uuid, amount_paise int4, destination varchar, status varchar, created_at timestamptz, updated_at timestamptz |
| `safety_events` | **id** uuid, expert_id uuid, kind varchar, reason varchar, booking_id uuid, latitude float8, longitude float8, resolved_at timestamptz, created_at timestamptz |
| `service_categories` | **id** uuid, slug varchar, title varchar, tagline varchar, price_paise int4, original_price_paise int4, rating numeric, display_order int4, active bool, created_at timestamptz, updated_at timestamptz, about varchar, duration_label varchar, included _text, not_included _text |
| `service_zones` | **id** uuid, name varchar, city varchar, latitude float8, longitude float8, radius_km float8, active bool, created_at timestamptz |
| `shop_items` | **id** varchar, section varchar, name varchar, about varchar, price_paise int4, sold_out bool, display_order int4 |
| `shop_orders` | **id** uuid, expert_id uuid, item_id varchar, price_paise int4, created_at timestamptz |
| `sms_outbox` | **id** uuid, created_by uuid, phone_enc text, message varchar, status varchar, attempts int4, next_attempt_at timestamptz, last_error varchar, sent_at timestamptz, created_at timestamptz |
| `stored_files` | **id** uuid, owner_user_id uuid, purpose varchar, content_type varchar, size_bytes int4, sha256 varchar, storage_key varchar, created_at timestamptz, key_id varchar |
| `stories` | **scene** varchar, title varchar, body varchar, display_order int4 |
| `support_messages` | **id** uuid, user_id uuid, sender varchar, body varchar, created_at timestamptz |
| `task_groups` | **id** uuid, title varchar, included _text, not_included _text, display_order int4 |
| `trip_shares` | **token_hash** varchar, booking_id uuid, created_by uuid, expires_at timestamptz, revoked_at timestamptz, created_at timestamptz |
| `user_blocks` | **blocker_id** uuid, **blocked_id** uuid, reason varchar, created_at timestamptz |
| `users` | **id** uuid, phone_e164 varchar, full_name varchar, email varchar, role varchar, status varchar, terms_accepted_at timestamptz, created_at timestamptz, updated_at timestamptz, gender varchar |
| `wallet_entries` | **id** uuid, user_id uuid, title varchar, detail varchar, amount_paise int8, booking_id uuid, created_at timestamptz |
| `wallets` | **user_id** uuid, cash_paise int8, bonus_paise int8, updated_at timestamptz |
| `zone_waitlist` | **user_id** uuid, **latitude** float8, **longitude** float8, created_at timestamptz |
