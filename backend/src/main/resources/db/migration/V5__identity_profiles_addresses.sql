-- Customer profile fields, audience-bound sessions, saved addresses, private files, audit.
-- Additive only: no existing row is changed or removed.

-- An expert signs in before giving a name, so the name becomes optional at the database level.
ALTER TABLE users ALTER COLUMN full_name DROP NOT NULL;
ALTER TABLE users ADD COLUMN gender varchar(10);
ALTER TABLE users ADD CONSTRAINT chk_users_gender CHECK (gender IN ('Male', 'Female', 'Other'));

-- Which app this login belongs to; the access token carries exactly this role.
ALTER TABLE refresh_tokens ADD COLUMN audience varchar(20) NOT NULL DEFAULT 'CUSTOMER';
ALTER TABLE refresh_tokens ADD CONSTRAINT chk_refresh_audience CHECK (audience IN ('CUSTOMER', 'HELPER', 'ADMIN'));

CREATE TABLE addresses (
    id         uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id    uuid         NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    label      varchar(30)  NOT NULL,
    line1      varchar(160) NOT NULL,
    line2      varchar(160) NOT NULL,
    latitude   double precision,
    longitude  double precision,
    selected   boolean      NOT NULL DEFAULT false,
    deleted_at timestamptz,
    created_at timestamptz  NOT NULL DEFAULT now(),
    updated_at timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT chk_address_label CHECK (char_length(btrim(label)) >= 1),
    CONSTRAINT chk_address_line1 CHECK (char_length(btrim(line1)) >= 4),
    CONSTRAINT chk_address_line2 CHECK (char_length(btrim(line2)) >= 4),
    CONSTRAINT chk_address_lat CHECK (latitude IS NULL OR latitude BETWEEN -90 AND 90),
    CONSTRAINT chk_address_lng CHECK (longitude IS NULL OR longitude BETWEEN -180 AND 180)
);
CREATE INDEX ix_addresses_user ON addresses (user_id) WHERE deleted_at IS NULL;
CREATE UNIQUE INDEX uq_address_one_selected ON addresses (user_id) WHERE selected AND deleted_at IS NULL;

-- Metadata for private uploads (KYC documents, job photos). Bytes live encrypted outside the database.
CREATE TABLE stored_files (
    id            uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_user_id uuid         NOT NULL REFERENCES users (id),
    purpose       varchar(20)  NOT NULL,
    content_type  varchar(40)  NOT NULL,
    size_bytes    integer      NOT NULL CHECK (size_bytes > 0),
    sha256        varchar(64)  NOT NULL,
    storage_key   varchar(120) NOT NULL UNIQUE,
    created_at    timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT chk_file_purpose CHECK (purpose IN ('KYC', 'JOB_BEFORE', 'JOB_AFTER'))
);

CREATE TABLE audit_log (
    id          bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    actor_id    uuid,
    action      varchar(60)  NOT NULL,
    entity_type varchar(40)  NOT NULL,
    entity_id   varchar(60),
    detail      varchar(500),
    created_at  timestamptz  NOT NULL DEFAULT now()
);
CREATE INDEX ix_audit_entity ON audit_log (entity_type, entity_id);

CREATE TABLE idempotency_keys (
    user_id      uuid         NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    scope        varchar(40)  NOT NULL,
    idem_key     varchar(80)  NOT NULL,
    request_hash varchar(64)  NOT NULL,
    response     text,
    created_at   timestamptz  NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, scope, idem_key)
);
CREATE INDEX ix_idempotency_created ON idempotency_keys (created_at);
