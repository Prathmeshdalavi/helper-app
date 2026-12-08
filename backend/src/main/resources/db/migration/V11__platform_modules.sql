-- Admin sign-in, financial ledger, notifications, safety, zones, tracking and chat.
-- Additive only: no existing row or column is removed.

ALTER TABLE otp_challenges ADD COLUMN locked_at timestamptz;

-- Administrators sign in with email, password and a time based code.
CREATE TABLE admin_accounts (
    user_id         uuid         PRIMARY KEY REFERENCES users (id),
    email           varchar(254) NOT NULL UNIQUE CHECK (email = lower(email)),
    password_hash   varchar(200) NOT NULL,
    admin_role      varchar(20)  NOT NULL CHECK (admin_role IN
        ('SUPER_ADMIN', 'OPERATIONS', 'FINANCE', 'VERIFICATION', 'SUPPORT')),
    totp_secret     text,                       -- AES-GCM ciphertext
    totp_enabled    boolean      NOT NULL DEFAULT false,
    last_totp_step  bigint,
    failed_attempts integer      NOT NULL DEFAULT 0,
    locked_until    timestamptz,
    active          boolean      NOT NULL DEFAULT true,
    created_at      timestamptz  NOT NULL DEFAULT now()
);

CREATE TABLE admin_sessions (
    id           uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id      uuid        NOT NULL REFERENCES admin_accounts (user_id) ON DELETE CASCADE,
    refresh_hash varchar(64) NOT NULL UNIQUE,
    last_seen_at timestamptz NOT NULL,
    expires_at   timestamptz NOT NULL,
    revoked_at   timestamptz,
    created_at   timestamptz NOT NULL DEFAULT now()
);

-- Double entry ledger. Rows can be added, never changed or removed.
CREATE TABLE ledger_journals (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    event_type varchar(30) NOT NULL,
    event_key  varchar(80) NOT NULL UNIQUE,     -- one journal per business event
    booking_id uuid        REFERENCES bookings (id),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp()
);

CREATE TABLE ledger_lines (
    id           bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    journal_id   uuid        NOT NULL REFERENCES ledger_journals (id),
    account      varchar(30) NOT NULL CHECK (account IN
        ('GATEWAY_CLEARING', 'CUSTOMER_FUNDS', 'WORKER_PAYABLE', 'PLATFORM_REVENUE', 'TAX_PAYABLE',
         'PAYOUT_CLEARING', 'WORKER_ADJUSTMENTS')),
    party_id     uuid,
    debit_paise  bigint      NOT NULL DEFAULT 0 CHECK (debit_paise >= 0),
    credit_paise bigint      NOT NULL DEFAULT 0 CHECK (credit_paise >= 0),
    CHECK ((debit_paise = 0) <> (credit_paise = 0))
);
CREATE INDEX ix_ledger_lines_journal ON ledger_lines (journal_id);
CREATE INDEX ix_ledger_lines_account ON ledger_lines (account, party_id);

CREATE FUNCTION ledger_is_append_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'ledger rows are append-only';
END $$;
CREATE TRIGGER trg_ledger_journals_append_only BEFORE UPDATE OR DELETE ON ledger_journals
    FOR EACH ROW EXECUTE FUNCTION ledger_is_append_only();
CREATE TRIGGER trg_ledger_lines_append_only BEFORE UPDATE OR DELETE ON ledger_lines
    FOR EACH ROW EXECUTE FUNCTION ledger_is_append_only();

CREATE FUNCTION ledger_must_balance() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (SELECT sum(debit_paise) - sum(credit_paise) FROM ledger_lines WHERE journal_id = NEW.journal_id) <> 0 THEN
        RAISE EXCEPTION 'ledger journal % does not balance', NEW.journal_id;
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER trg_ledger_balance AFTER INSERT ON ledger_lines
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION ledger_must_balance();

-- Payout controls: maker-checker, and a hold after the destination changes.
ALTER TABLE payouts ADD COLUMN created_by uuid REFERENCES users (id);
ALTER TABLE payouts ADD COLUMN approved_by uuid REFERENCES users (id);
ALTER TABLE payouts ADD COLUMN approved_at timestamptz;
ALTER TABLE payouts ADD CONSTRAINT chk_payout_two_people
    CHECK (approved_by IS NULL OR created_by IS NULL OR approved_by <> created_by);
ALTER TABLE payout_accounts ADD COLUMN verification_status varchar(12) NOT NULL DEFAULT 'UNVERIFIED'
    CHECK (verification_status IN ('UNVERIFIED', 'PENDING', 'VERIFIED', 'REJECTED'));
ALTER TABLE payout_accounts ADD COLUMN hold_until timestamptz;

CREATE TABLE notifications (
    id         uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id    uuid         NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    type       varchar(40)  NOT NULL,
    title      varchar(120) NOT NULL,
    body       varchar(300) NOT NULL,
    booking_id uuid         REFERENCES bookings (id) ON DELETE CASCADE,
    dedupe_key varchar(120) NOT NULL UNIQUE,
    read_at    timestamptz,
    created_at timestamptz  NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX ix_notifications_user ON notifications (user_id, created_at DESC);

CREATE TABLE notification_outbox (
    id              uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    notification_id uuid         NOT NULL REFERENCES notifications (id) ON DELETE CASCADE,
    channel         varchar(10)  NOT NULL CHECK (channel IN ('PUSH', 'SMS', 'WHATSAPP')),
    status          varchar(10)  NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'SENT', 'FAILED')),
    attempts        integer      NOT NULL DEFAULT 0,
    next_attempt_at timestamptz  NOT NULL DEFAULT now(),
    last_error      varchar(200),
    sent_at         timestamptz,
    UNIQUE (notification_id, channel)
);
CREATE INDEX ix_outbox_due ON notification_outbox (next_attempt_at) WHERE status = 'PENDING';

CREATE TABLE device_tokens (
    token      varchar(300) PRIMARY KEY,
    user_id    uuid         NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    platform   varchar(10)  NOT NULL CHECK (platform IN ('ANDROID', 'IOS', 'WEB')),
    updated_at timestamptz  NOT NULL DEFAULT now()
);

CREATE TABLE emergency_contacts (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id    uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    name       varchar(60) NOT NULL,
    phone_e164 varchar(16) NOT NULL CHECK (phone_e164 ~ '^\+91[6-9][0-9]{9}$'),
    relation   varchar(30) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (user_id, phone_e164)
);

CREATE TABLE user_blocks (
    blocker_id uuid         NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    blocked_id uuid         NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    reason     varchar(200),
    created_at timestamptz  NOT NULL DEFAULT now(),
    PRIMARY KEY (blocker_id, blocked_id),
    CHECK (blocker_id <> blocked_id)
);

CREATE TABLE complaints (
    id          uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    booking_id  uuid         NOT NULL REFERENCES bookings (id),
    user_id     uuid         NOT NULL REFERENCES users (id),
    category    varchar(20)  NOT NULL CHECK (category IN ('SERVICE', 'SAFETY', 'PAYMENT', 'BEHAVIOUR', 'OTHER')),
    description varchar(1000) NOT NULL,
    status      varchar(10)  NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'RESOLVED', 'REJECTED')),
    resolution  varchar(500),
    resolved_by uuid         REFERENCES users (id),
    resolved_at timestamptz,
    created_at  timestamptz  NOT NULL DEFAULT now(),
    UNIQUE (booking_id, user_id, category)
);

CREATE TABLE consents (
    user_id     uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    document    varchar(30) NOT NULL,
    version     varchar(20) NOT NULL,
    accepted_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, document, version)
);

-- Operational zones are entered by operations; none are seeded, so nothing is restricted until then.
CREATE TABLE service_zones (
    id         uuid             PRIMARY KEY DEFAULT gen_random_uuid(),
    name       varchar(60)      NOT NULL UNIQUE,
    city       varchar(20)      NOT NULL CHECK (city IN ('Mumbai', 'Navi Mumbai', 'Thane')),
    latitude   double precision NOT NULL CHECK (latitude BETWEEN -90 AND 90),
    longitude  double precision NOT NULL CHECK (longitude BETWEEN -180 AND 180),
    radius_km  double precision NOT NULL CHECK (radius_km > 0 AND radius_km <= 50),
    active     boolean          NOT NULL DEFAULT true,
    created_at timestamptz      NOT NULL DEFAULT now()
);

CREATE TABLE expert_zones (
    expert_id uuid NOT NULL REFERENCES experts (user_id) ON DELETE CASCADE,
    zone_id   uuid NOT NULL REFERENCES service_zones (id) ON DELETE CASCADE,
    PRIMARY KEY (expert_id, zone_id)
);

CREATE TABLE zone_waitlist (
    user_id    uuid             NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    latitude   double precision NOT NULL,
    longitude  double precision NOT NULL,
    created_at timestamptz      NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, latitude, longitude)
);

CREATE TABLE location_history (
    id          bigint           GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    expert_id   uuid             NOT NULL REFERENCES experts (user_id) ON DELETE CASCADE,
    booking_id  uuid             REFERENCES bookings (id),
    latitude    double precision NOT NULL,
    longitude   double precision NOT NULL,
    recorded_at timestamptz      NOT NULL DEFAULT now()
);
CREATE INDEX ix_location_history_expert ON location_history (expert_id, recorded_at DESC);
CREATE INDEX ix_location_history_age ON location_history (recorded_at);

CREATE TABLE chat_messages (
    id         bigint        GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    booking_id uuid          NOT NULL REFERENCES bookings (id) ON DELETE CASCADE,
    sender_id  uuid          NOT NULL REFERENCES users (id),
    body       varchar(1000) NOT NULL,
    created_at timestamptz   NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX ix_chat_booking ON chat_messages (booking_id, id);

-- Requests are now broadcast: several experts may hold the same visit, the first to accept wins.
DROP INDEX uq_offer_pending_booking;
CREATE INDEX ix_offer_booking ON job_offers (booking_id, status);
