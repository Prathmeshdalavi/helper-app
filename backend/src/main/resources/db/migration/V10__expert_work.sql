-- Expert earnings, shifts, rewards, shop, benefits, training, referrals and updates.

CREATE TABLE payout_accounts (
    expert_id  uuid        PRIMARY KEY REFERENCES experts (user_id),
    kind       varchar(4)  NOT NULL CHECK (kind IN ('UPI', 'BANK')),
    masked     varchar(60) NOT NULL,
    secret     text        NOT NULL,          -- AES-GCM ciphertext, never the plain account
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE earning_entries (
    id           uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    expert_id    uuid        NOT NULL REFERENCES experts (user_id),
    type         varchar(16) NOT NULL CHECK (type IN
        ('JOB', 'INCENTIVE', 'REFERRAL', 'TIP', 'PRODUCT_COST', 'CASH_COLLECTED', 'EARLY_PAYOUT')),
    amount_paise integer     NOT NULL CHECK (amount_paise > 0),
    booking_id   uuid        REFERENCES bookings (id),
    occurred_on  date        NOT NULL,
    payout_id    uuid,
    created_at   timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_earnings_expert ON earning_entries (expert_id, occurred_on);
CREATE UNIQUE INDEX uq_earning_per_job ON earning_entries (booking_id) WHERE type = 'JOB';

CREATE TABLE payouts (
    id           uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    expert_id    uuid        NOT NULL REFERENCES experts (user_id),
    amount_paise integer     NOT NULL CHECK (amount_paise > 0),
    kind         varchar(10) NOT NULL CHECK (kind IN ('WEEKLY', 'EARLY')),
    status       varchar(12) NOT NULL CHECK (status IN ('processing', 'paid', 'failed')),
    paid_on      date        NOT NULL,
    created_at   timestamptz NOT NULL DEFAULT now(),
    updated_at   timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_payouts_expert ON payouts (expert_id, paid_on DESC);

CREATE TABLE coin_entries (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    expert_id  uuid        NOT NULL REFERENCES experts (user_id),
    source     varchar(12) NOT NULL CHECK (source IN ('earlyStart', 'perfectJob', 'streak')),
    coins      integer     NOT NULL CHECK (coins > 0),
    earned_on  date        NOT NULL,
    booking_id uuid        REFERENCES bookings (id),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_coins_expert ON coin_entries (expert_id, earned_on);
CREATE UNIQUE INDEX uq_coin_daily ON coin_entries (expert_id, source, earned_on) WHERE source <> 'perfectJob';
CREATE UNIQUE INDEX uq_coin_job ON coin_entries (booking_id) WHERE source = 'perfectJob';

CREATE TABLE attendance (
    expert_id  uuid        NOT NULL REFERENCES experts (user_id),
    day        date        NOT NULL,
    present    boolean     NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (expert_id, day)
);

CREATE TABLE leaves (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    expert_id  uuid        NOT NULL REFERENCES experts (user_id),
    from_date  date        NOT NULL,
    to_date    date        NOT NULL,
    reason     varchar(20) NOT NULL CHECK (reason IN ('Period leave', 'Sick', 'Family', 'Other')),
    status     varchar(10) NOT NULL CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK (to_date >= from_date)
);
CREATE INDEX ix_leaves_expert ON leaves (expert_id, from_date);

CREATE TABLE overtime_slots (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    day        date        NOT NULL,
    start_time time        NOT NULL,
    end_time   time        NOT NULL,
    pay_paise  integer     NOT NULL CHECK (pay_paise > 0),
    capacity   integer     NOT NULL DEFAULT 1 CHECK (capacity > 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK (end_time > start_time),
    UNIQUE (day, start_time, end_time)
);

CREATE TABLE overtime_claims (
    slot_id    uuid        NOT NULL REFERENCES overtime_slots (id) ON DELETE CASCADE,
    expert_id  uuid        NOT NULL REFERENCES experts (user_id),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (slot_id, expert_id)
);

CREATE TABLE safety_events (
    id          uuid             PRIMARY KEY DEFAULT gen_random_uuid(),
    expert_id   uuid             NOT NULL REFERENCES experts (user_id),
    kind        varchar(20)      NOT NULL CHECK (kind IN ('SOS', 'EMERGENCY_LOGOUT')),
    reason      varchar(60),
    booking_id  uuid             REFERENCES bookings (id),
    latitude    double precision,
    longitude   double precision,
    resolved_at timestamptz,
    created_at  timestamptz      NOT NULL DEFAULT now()
);
CREATE INDEX ix_safety_open ON safety_events (created_at) WHERE resolved_at IS NULL;

CREATE TABLE shop_items (
    id            varchar(20)  PRIMARY KEY,
    section       varchar(12)  NOT NULL CHECK (section IN ('uniform', 'accessories')),
    name          varchar(60)  NOT NULL,
    about         varchar(160) NOT NULL,
    price_paise   integer      NOT NULL CHECK (price_paise > 0),
    sold_out      boolean      NOT NULL DEFAULT false,
    display_order integer      NOT NULL
);
INSERT INTO shop_items (id, section, name, about, price_paise, sold_out, display_order) VALUES
 ('apron', 'uniform', 'Work apron', 'Two deep pockets, washes easily.', 14000, false, 1),
 ('tunic', 'uniform', 'Uniform tunic', 'Soft cotton in HerCare lavender.', 32000, true, 2),
 ('cycle', 'accessories', 'Ladies cycle', 'Step-through frame with basket and carrier.', 480000, true, 3),
 ('cycle-dp', 'accessories', 'Cycle down payment', 'Pay part now and the rest from later payouts.', 160000, false, 4),
 ('kit', 'accessories', 'Care kit', 'Gloves, masks and hand cream.', 7000, false, 5),
 ('bag', 'accessories', 'Tote bag', 'Room for your uniform and lunch.', 18000, false, 6),
 ('bottle', 'accessories', 'Steel bottle', 'Keeps water cool through a shift.', 15000, false, 7),
 ('umbrella', 'accessories', 'Folding umbrella', 'Small enough for your bag.', 22000, false, 8);

CREATE TABLE shop_orders (
    id          uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    expert_id   uuid        NOT NULL REFERENCES experts (user_id),
    item_id     varchar(20) NOT NULL REFERENCES shop_items (id),
    price_paise integer     NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now(),
    UNIQUE (expert_id, item_id)
);

CREATE TABLE courses (
    id            varchar(20) PRIMARY KEY,
    title         varchar(80) NOT NULL,
    minutes       integer     NOT NULL,
    lessons       text[]      NOT NULL,
    display_order integer     NOT NULL
);
INSERT INTO courses (id, title, minutes, lessons, display_order) VALUES
 ('safety', 'Staying safe at work', 8, ARRAY['Before you enter a home','Using SOS','Saying no politely'], 1),
 ('kitchen', 'A spotless kitchen', 12, ARRAY['Order of cleaning','Greasy surfaces','Fridge hygiene'], 2),
 ('manners', 'Greeting customers', 5, ARRAY['Your first minute','Asking about preferences'], 3);

CREATE TABLE course_progress (
    expert_id    uuid        NOT NULL REFERENCES experts (user_id),
    course_id    varchar(20) NOT NULL REFERENCES courses (id),
    lessons_done integer     NOT NULL CHECK (lessons_done >= 0),
    PRIMARY KEY (expert_id, course_id)
);

CREATE TABLE expert_referrals (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    expert_id  uuid        NOT NULL REFERENCES experts (user_id),
    name       varchar(60) NOT NULL,
    phone_e164 varchar(16) NOT NULL CHECK (phone_e164 ~ '^\+91[6-9][0-9]{9}$'),
    status     varchar(12) NOT NULL DEFAULT 'Invited' CHECK (status IN ('Invited', 'Joined', 'Rewarded')),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (expert_id, phone_e164)
);

CREATE TABLE nominees (
    expert_id  uuid        PRIMARY KEY REFERENCES experts (user_id),
    name       varchar(60) NOT NULL,
    relation   varchar(10) NOT NULL CHECK (relation IN ('Spouse', 'Child', 'Parent', 'Sibling')),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE insurance_policies (
    expert_id   uuid        NOT NULL REFERENCES experts (user_id),
    kind        varchar(10) NOT NULL CHECK (kind IN ('HEALTH', 'ACCIDENT')),
    policy_no   varchar(40) NOT NULL,
    plan_name   varchar(60) NOT NULL,
    cover_paise bigint      NOT NULL CHECK (cover_paise > 0),
    valid_till  date        NOT NULL,
    PRIMARY KEY (expert_id, kind)
);

CREATE TABLE hospitals (
    id        uuid             PRIMARY KEY DEFAULT gen_random_uuid(),
    name      varchar(100)     NOT NULL,
    area      varchar(80)      NOT NULL,
    latitude  double precision,
    longitude double precision,
    active    boolean          NOT NULL DEFAULT true,
    UNIQUE (name, area)
);

CREATE TABLE announcements (
    id           uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    kind         varchar(10)  NOT NULL CHECK (kind IN ('info', 'incentive')),
    title        varchar(100) NOT NULL,
    body         varchar(500) NOT NULL,
    published_at timestamptz  NOT NULL DEFAULT now(),
    active       boolean      NOT NULL DEFAULT true
);

CREATE TABLE stories (
    scene         varchar(20)  PRIMARY KEY,
    title         varchar(80)  NOT NULL,
    body          varchar(300) NOT NULL,
    display_order integer      NOT NULL
);
INSERT INTO stories (scene, title, body, display_order) VALUES
 ('earn', 'Peak hours', 'Mornings from 8 to 11 have the most requests. Be online early.', 1),
 ('safe', 'Your safety', 'SOS is on every job screen. Use it whenever you feel unsafe.', 2),
 ('flexible', 'Plan your week', 'Mark attendance the evening before so jobs reach you first.', 3);
