-- Reference content the customer app currently hardcodes. Values copied from the app's demo files.

ALTER TABLE service_categories ADD COLUMN about varchar(600) NOT NULL DEFAULT '';
ALTER TABLE service_categories ADD COLUMN duration_label varchar(30) NOT NULL DEFAULT '1 hour';
ALTER TABLE service_categories ADD COLUMN included text[] NOT NULL DEFAULT '{}';
ALTER TABLE service_categories ADD COLUMN not_included text[] NOT NULL DEFAULT '{}';

CREATE TABLE extra_services (
    id            uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    title         varchar(80)  NOT NULL UNIQUE,
    tagline       varchar(160) NOT NULL,
    price_paise   integer      NOT NULL CHECK (price_paise >= 0),
    display_order integer      NOT NULL,
    active        boolean      NOT NULL DEFAULT true
);
INSERT INTO extra_services (title, tagline, price_paise, display_order) VALUES
 ('Bathroom cleaning', 'Toilet, sink, mirrors and floor', 17900, 1),
 ('Dishwashing', 'Utensils and a clean sink', 9900, 2),
 ('Sofa & carpet care', 'Vacuum and spot clean', 24900, 3),
 ('Garden care', 'Water, trim and tidy plants', 19900, 4),
 ('Window cleaning', 'Interior glass and grills', 22900, 5),
 ('Kitchen deep clean', 'Slab, stove, fridge and shelves', 29900, 6),
 ('Wardrobe organising', 'Sort, fold and arrange', 18900, 7),
 ('Grocery & errands', 'Pick-ups around the neighbourhood', 12900, 8);

CREATE TABLE booking_options (
    kind                 varchar(10) NOT NULL CHECK (kind IN ('SCHEDULE', 'INSTANT', 'EXTEND')),
    minutes              integer     NOT NULL CHECK (minutes > 0),
    price_paise          integer     NOT NULL CHECK (price_paise > 0),
    original_price_paise integer     NOT NULL,
    active               boolean     NOT NULL DEFAULT true,
    PRIMARY KEY (kind, minutes),
    CHECK (original_price_paise >= price_paise)
);
INSERT INTO booking_options (kind, minutes, price_paise, original_price_paise) VALUES
 ('SCHEDULE', 30, 7900, 15000), ('SCHEDULE', 60, 12900, 25000), ('SCHEDULE', 90, 17900, 35000),
 ('SCHEDULE', 120, 22900, 45000), ('SCHEDULE', 180, 32900, 65000),
 ('INSTANT', 30, 9900, 18000), ('INSTANT', 60, 14900, 29900), ('INSTANT', 90, 19900, 39900),
 ('INSTANT', 120, 24900, 49900), ('INSTANT', 180, 34900, 69900), ('INSTANT', 240, 44900, 89900),
 ('EXTEND', 15, 4900, 4900), ('EXTEND', 30, 7900, 7900), ('EXTEND', 45, 10900, 10900), ('EXTEND', 60, 12900, 12900);

CREATE TABLE task_groups (
    id            uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    title         varchar(60) NOT NULL UNIQUE,
    included      text[]      NOT NULL,
    not_included  text[]      NOT NULL DEFAULT '{}',
    display_order integer     NOT NULL
);

CREATE TABLE offers (
    code          varchar(20)  PRIMARY KEY,
    title         varchar(80)  NOT NULL,
    detail        varchar(200) NOT NULL,
    display_order integer      NOT NULL,
    active        boolean      NOT NULL DEFAULT true
);
INSERT INTO offers (code, title, detail, display_order) VALUES
 ('FIRST20', '20% off your first booking', 'Applied automatically at checkout. Valid on any service.', 1),
 ('HABIT3', '3 visits, one low price', 'Book three one-hour visits together and save on each.', 2),
 ('WEEKDAY', 'Cheaper on weekday mornings', 'Visits between 7 and 11 am, Monday to Friday.', 3);

CREATE TABLE faqs (
    id            uuid          PRIMARY KEY DEFAULT gen_random_uuid(),
    category      varchar(60)   NOT NULL,
    question      varchar(200)  NOT NULL,
    answer        varchar(1000) NOT NULL,
    action        varchar(20)   CHECK (action IN ('chat', 'profile', 'book')),
    display_order integer       NOT NULL,
    active        boolean       NOT NULL DEFAULT true,
    UNIQUE (category, question)
);

CREATE TABLE support_messages (
    id         uuid          PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id    uuid          NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    sender     varchar(10)   NOT NULL CHECK (sender IN ('CUSTOMER', 'AGENT', 'SYSTEM')),
    body       varchar(1000) NOT NULL CHECK (char_length(btrim(body)) >= 1),
    created_at timestamptz   NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX ix_support_user ON support_messages (user_id, created_at);
