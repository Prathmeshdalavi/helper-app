-- Tips, rescheduling, no-shows, coupons, receipts, onboarding checks, safety and service areas.
-- Additive: no existing row, column or identifier is removed or rewritten.

ALTER TABLE payments DROP CONSTRAINT payments_purpose_check;
ALTER TABLE payments ADD CONSTRAINT payments_purpose_check
    CHECK (purpose IN ('BOOKING', 'EXTENSION', 'TOPUP', 'TIP'));
CREATE UNIQUE INDEX uq_payment_one_tip_success ON payments (booking_id)
    WHERE purpose = 'TIP' AND status = 'SUCCEEDED';
CREATE UNIQUE INDEX uq_earning_one_tip ON earning_entries (booking_id) WHERE type = 'TIP';

ALTER TABLE bookings ADD COLUMN reschedule_count smallint NOT NULL DEFAULT 0;
ALTER TABLE bookings ADD COLUMN discount_paise integer NOT NULL DEFAULT 0 CHECK (discount_paise >= 0);

-- Nothing is seeded: whether the advertised offers discount a bill is not decided.
CREATE TABLE coupons (
    code               varchar(20) PRIMARY KEY CHECK (code ~ '^[A-Z0-9]{3,20}$'),
    percent            smallint    CHECK (percent BETWEEN 1 AND 100),
    flat_paise         integer     CHECK (flat_paise > 0),
    max_discount_paise integer     CHECK (max_discount_paise > 0),
    min_service_paise  integer     NOT NULL DEFAULT 0 CHECK (min_service_paise >= 0),
    first_booking_only boolean     NOT NULL DEFAULT false,
    per_user_limit     integer     NOT NULL DEFAULT 1 CHECK (per_user_limit > 0),
    total_limit        integer     CHECK (total_limit > 0),
    starts_at          timestamptz NOT NULL DEFAULT now(),
    ends_at            timestamptz,
    active             boolean     NOT NULL DEFAULT true,
    CHECK ((percent IS NULL) <> (flat_paise IS NULL))
);
CREATE TABLE coupon_redemptions (
    booking_id     uuid        PRIMARY KEY REFERENCES bookings (id) ON DELETE CASCADE,
    coupon_code    varchar(20) NOT NULL REFERENCES coupons (code),
    user_id        uuid        NOT NULL REFERENCES users (id),
    discount_paise integer     NOT NULL CHECK (discount_paise > 0),
    created_at     timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_redemptions_coupon ON coupon_redemptions (coupon_code, user_id);

-- A receipt is a frozen record of a finished or charged booking. It is not a GST tax invoice.
CREATE SEQUENCE receipt_number_seq START 1;
CREATE TABLE receipts (
    booking_id uuid        PRIMARY KEY REFERENCES bookings (id),
    number     varchar(16) NOT NULL UNIQUE,
    snapshot   text        NOT NULL,
    issued_at  timestamptz NOT NULL DEFAULT now()
);
CREATE TRIGGER trg_receipts_append_only BEFORE UPDATE OR DELETE ON receipts
    FOR EACH ROW EXECUTE FUNCTION ledger_is_append_only();

CREATE TABLE booking_incidents (
    id          uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    booking_id  uuid         NOT NULL REFERENCES bookings (id) ON DELETE CASCADE,
    expert_id   uuid         NOT NULL REFERENCES experts (user_id),
    kind        varchar(20)  NOT NULL CHECK (kind IN
        ('CUSTOMER_NO_SHOW', 'WORKER_NO_SHOW', 'OVERDUE', 'UNSAFE_CHECK_IN')),
    reported_by uuid         REFERENCES users (id),
    note        varchar(200),
    resolved_by uuid         REFERENCES users (id),
    resolved_at timestamptz,
    created_at  timestamptz  NOT NULL DEFAULT now(),
    UNIQUE (booking_id, kind, expert_id)
);
CREATE INDEX ix_incidents_open ON booking_incidents (created_at) WHERE resolved_at IS NULL;

ALTER TABLE safety_events DROP CONSTRAINT safety_events_kind_check;
ALTER TABLE safety_events ADD CONSTRAINT safety_events_kind_check
    CHECK (kind IN ('SOS', 'EMERGENCY_LOGOUT', 'CHECK_IN_ALERT'));

-- Only a hash of the share token is kept.
CREATE TABLE trip_shares (
    token_hash varchar(64) PRIMARY KEY,
    booking_id uuid        NOT NULL REFERENCES bookings (id) ON DELETE CASCADE,
    created_by uuid        NOT NULL REFERENCES users (id),
    expires_at timestamptz NOT NULL,
    revoked_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_trip_shares_booking ON trip_shares (booking_id, created_by);

CREATE TABLE expert_onboarding (
    expert_id                 uuid        PRIMARY KEY REFERENCES experts (user_id) ON DELETE CASCADE,
    date_of_birth             date,
    address_proof_verified_at timestamptz,
    liveness_verified_at      timestamptz,
    skill_assessed_at         timestamptz,
    training_passed_at        timestamptz,
    approved_at               timestamptz,
    approved_by               uuid        REFERENCES users (id),
    updated_at                timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE expert_references (
    id          uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    expert_id   uuid        NOT NULL REFERENCES experts (user_id) ON DELETE CASCADE,
    name        varchar(60) NOT NULL,
    phone_e164  varchar(16) NOT NULL,
    relation    varchar(30) NOT NULL,
    verified_at timestamptz,
    verified_by uuid        REFERENCES users (id),
    created_at  timestamptz NOT NULL DEFAULT now(),
    UNIQUE (expert_id, phone_e164)
);

CREATE TABLE notification_preferences (
    user_id    uuid        PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    language   varchar(10) NOT NULL DEFAULT 'English' CHECK (language IN ('English', 'Hindi', 'Marathi')),
    marketing  boolean     NOT NULL DEFAULT false,
    updated_at timestamptz NOT NULL DEFAULT now()
);

-- Approved service areas: Mumbai, Navi Mumbai and Thane. The circles are provisional approximations
-- for operations to refine; they apply only to addresses that carry coordinates.
INSERT INTO service_zones (name, city, latitude, longitude, radius_km) VALUES
 ('Mumbai', 'Mumbai', 19.0760, 72.8777, 22),
 ('Navi Mumbai', 'Navi Mumbai', 19.0330, 73.0297, 15),
 ('Thane', 'Thane', 19.2183, 72.9781, 10)
ON CONFLICT (name) DO NOTHING;
