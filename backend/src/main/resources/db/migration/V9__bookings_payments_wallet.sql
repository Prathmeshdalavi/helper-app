-- Bookings, dispatch, ratings, payments and the customer wallet. Money is integer paise.

CREATE SEQUENCE booking_code_seq START 1001;

CREATE TABLE bookings (
    id                  uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    code                varchar(16)  NOT NULL UNIQUE,
    customer_id         uuid         NOT NULL REFERENCES users (id),
    service_title       varchar(80)  NOT NULL,
    kind                varchar(10)  NOT NULL CHECK (kind IN ('SCHEDULED', 'INSTANT')),
    status              varchar(16)  NOT NULL CHECK (status IN
        ('PENDING_PAYMENT', 'CONFIRMED', 'ASSIGNED', 'ARRIVED', 'IN_PROGRESS', 'COMPLETED', 'CANCELLED')),
    start_at            timestamptz  NOT NULL,
    minutes             integer      NOT NULL CHECK (minutes > 0),
    service_paise       integer      NOT NULL CHECK (service_paise > 0),
    original_paise      integer      NOT NULL,
    platform_fee_paise  integer      NOT NULL CHECK (platform_fee_paise >= 0),
    tax_paise           integer      NOT NULL CHECK (tax_paise >= 0),
    total_paise         integer      NOT NULL,
    address_label       varchar(30)  NOT NULL,
    address_line1       varchar(160) NOT NULL,
    address_line2       varchar(160) NOT NULL,
    latitude            double precision,
    longitude           double precision,
    preferred_expert_id uuid         REFERENCES experts (user_id),
    expert_id           uuid         REFERENCES experts (user_id),
    eta_minutes         integer,
    check_in_code       varchar(4)   NOT NULL,
    check_out_code      varchar(4)   NOT NULL,
    paid_with           varchar(40),
    extra_minutes       integer      NOT NULL DEFAULT 0 CHECK (extra_minutes >= 0),
    extra_paise         integer      NOT NULL DEFAULT 0 CHECK (extra_paise >= 0),
    expert_pay_paise    integer,
    done_tasks          text[]       NOT NULL DEFAULT '{}',
    before_photo_id     uuid         REFERENCES stored_files (id),
    after_photo_id      uuid         REFERENCES stored_files (id),
    assigned_at         timestamptz,
    arrived_at          timestamptz,
    started_at          timestamptz,
    completed_at        timestamptz,
    cancelled_at        timestamptz,
    cancel_fee_paise    integer,
    refund_paise        integer,
    created_at          timestamptz  NOT NULL DEFAULT now(),
    updated_at          timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT chk_booking_total CHECK (total_paise = service_paise + platform_fee_paise + tax_paise),
    CONSTRAINT chk_booking_original CHECK (original_paise >= service_paise),
    CONSTRAINT chk_booking_expert CHECK (status NOT IN ('ASSIGNED', 'ARRIVED', 'IN_PROGRESS', 'COMPLETED')
        OR expert_id IS NOT NULL)
);
CREATE INDEX ix_bookings_customer ON bookings (customer_id, created_at DESC);
CREATE INDEX ix_bookings_expert ON bookings (expert_id, created_at DESC);
CREATE INDEX ix_bookings_dispatch ON bookings (start_at) WHERE status = 'CONFIRMED';
-- An expert can only be on one live visit at a time.
CREATE UNIQUE INDEX uq_expert_one_live_job ON bookings (expert_id)
    WHERE status IN ('ASSIGNED', 'ARRIVED', 'IN_PROGRESS');

CREATE TABLE booking_status_history (
    id         bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    booking_id uuid        NOT NULL REFERENCES bookings (id) ON DELETE CASCADE,
    status     varchar(16) NOT NULL,
    actor_id   uuid,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX ix_booking_history ON booking_status_history (booking_id, id);

CREATE TABLE job_offers (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    booking_id uuid        NOT NULL REFERENCES bookings (id) ON DELETE CASCADE,
    expert_id  uuid        NOT NULL REFERENCES experts (user_id) ON DELETE CASCADE,
    status     varchar(10) NOT NULL CHECK (status IN ('PENDING', 'ACCEPTED', 'DECLINED', 'EXPIRED', 'WITHDRAWN')),
    pay_paise  integer     NOT NULL CHECK (pay_paise >= 0),
    expires_at timestamptz NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (booking_id, expert_id)
);
CREATE UNIQUE INDEX uq_offer_pending_expert ON job_offers (expert_id) WHERE status = 'PENDING';
CREATE UNIQUE INDEX uq_offer_pending_booking ON job_offers (booking_id) WHERE status = 'PENDING';

CREATE TABLE booking_ratings (
    booking_id uuid        PRIMARY KEY REFERENCES bookings (id) ON DELETE CASCADE,
    stars      smallint    NOT NULL CHECK (stars BETWEEN 1 AND 5),
    extra_star boolean     NOT NULL DEFAULT false CHECK (NOT extra_star OR stars = 5),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE customer_ratings (
    booking_id uuid        PRIMARY KEY REFERENCES bookings (id) ON DELETE CASCADE,
    stars      smallint    NOT NULL CHECK (stars BETWEEN 1 AND 5),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE wallets (
    user_id     uuid        PRIMARY KEY REFERENCES users (id),
    cash_paise  bigint      NOT NULL DEFAULT 0 CHECK (cash_paise >= 0),
    bonus_paise bigint      NOT NULL DEFAULT 0 CHECK (bonus_paise >= 0),
    updated_at  timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE wallet_entries (
    id           uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id      uuid         NOT NULL REFERENCES wallets (user_id),
    title        varchar(120) NOT NULL,
    detail       varchar(120),
    amount_paise bigint       NOT NULL CHECK (amount_paise <> 0),
    booking_id   uuid         REFERENCES bookings (id),
    created_at   timestamptz  NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX ix_wallet_entries_user ON wallet_entries (user_id, created_at DESC);

CREATE TABLE payments (
    id             uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id        uuid        NOT NULL REFERENCES users (id),
    purpose        varchar(10) NOT NULL CHECK (purpose IN ('BOOKING', 'EXTENSION', 'TOPUP')),
    booking_id     uuid        REFERENCES bookings (id),
    extend_minutes integer,
    amount_paise   integer     NOT NULL CHECK (amount_paise > 0),
    method         varchar(10) NOT NULL CHECK (method IN ('WALLET', 'UPI')),
    method_label   varchar(40) NOT NULL,
    status         varchar(10) NOT NULL CHECK (status IN ('PENDING', 'SUCCEEDED', 'FAILED')),
    provider       varchar(20) NOT NULL,
    provider_ref   varchar(80) UNIQUE,
    created_at     timestamptz NOT NULL DEFAULT now(),
    updated_at     timestamptz NOT NULL DEFAULT now(),
    CHECK ((purpose = 'TOPUP') = (booking_id IS NULL))
);
CREATE INDEX ix_payments_user ON payments (user_id, created_at DESC);
CREATE INDEX ix_payments_booking ON payments (booking_id);
-- Stops two simultaneous charges for the same booking.
CREATE UNIQUE INDEX uq_payment_one_open ON payments (booking_id, purpose) WHERE status = 'PENDING';
CREATE UNIQUE INDEX uq_payment_one_booking_success ON payments (booking_id)
    WHERE purpose = 'BOOKING' AND status = 'SUCCEEDED';

CREATE TABLE refunds (
    id           uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id      uuid        NOT NULL REFERENCES users (id),
    booking_id   uuid        REFERENCES bookings (id),
    payment_id   uuid        NOT NULL REFERENCES payments (id),
    amount_paise integer     NOT NULL CHECK (amount_paise > 0),
    destination  varchar(10) NOT NULL CHECK (destination IN ('WALLET', 'SOURCE')),
    status       varchar(10) NOT NULL CHECK (status IN ('PENDING', 'COMPLETED', 'FAILED')),
    created_at   timestamptz NOT NULL DEFAULT now(),
    updated_at   timestamptz NOT NULL DEFAULT now(),
    UNIQUE (payment_id)
);
CREATE INDEX ix_refunds_user ON refunds (user_id, created_at DESC);

CREATE TABLE payment_events (
    event_id   varchar(80) PRIMARY KEY,
    created_at timestamptz NOT NULL DEFAULT now()
);
