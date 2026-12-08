-- Additive only: no column or row is removed.

-- Personal details move into encrypted columns. The application encrypts what is already stored,
-- checks that it reads back, and only then clears the plain value (see EncryptionMaintenance).
ALTER TABLE emergency_contacts
    ADD COLUMN name_enc text, ADD COLUMN phone_enc text, ADD COLUMN relation_enc text,
    ALTER COLUMN name DROP NOT NULL, ALTER COLUMN phone_e164 DROP NOT NULL, ALTER COLUMN relation DROP NOT NULL;

ALTER TABLE expert_references
    ADD COLUMN name_enc text, ADD COLUMN phone_enc text, ADD COLUMN relation_enc text,
    ALTER COLUMN name DROP NOT NULL, ALTER COLUMN phone_e164 DROP NOT NULL, ALTER COLUMN relation DROP NOT NULL;

ALTER TABLE nominees ADD COLUMN name_enc text, ALTER COLUMN name DROP NOT NULL;

ALTER TABLE expert_onboarding ADD COLUMN date_of_birth_enc text;

-- Which key sealed each file, so rotation can find the ones still on an old key.
ALTER TABLE stored_files ADD COLUMN key_id varchar(8);

-- A deleted account keeps its row for bookings, payments and the ledger, with no identity left in it.
ALTER TABLE users DROP CONSTRAINT chk_users_status;
ALTER TABLE users ADD CONSTRAINT chk_users_status CHECK (status IN ('ACTIVE', 'BLOCKED', 'DELETED'));
ALTER TABLE users DROP CONSTRAINT chk_users_phone;
ALTER TABLE users ADD CONSTRAINT chk_users_phone CHECK (
    phone_e164 ~ '^\+91[6-9][0-9]{9}$' OR (status = 'DELETED' AND phone_e164 ~ '^x[0-9a-f]{15}$'));

CREATE TABLE account_deletions (
    user_id     uuid        PRIMARY KEY REFERENCES users (id),
    deleted_at  timestamptz NOT NULL DEFAULT now(),
    -- What was kept because money, tax, safety or legal records depend on it.
    retained    text        NOT NULL
);

-- What the server itself saw when a no-show was reported.
CREATE TABLE incident_evidence (
    id              uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    incident_id     uuid         NOT NULL REFERENCES booking_incidents (id) ON DELETE CASCADE,
    submitted_by    uuid         NOT NULL REFERENCES users (id),
    kind            varchar(10)  NOT NULL CHECK (kind IN ('SNAPSHOT', 'PHOTO')),
    file_id         uuid         REFERENCES stored_files (id),
    -- Encrypted; sha256 is of the readable content, so a change would show.
    details_enc     text,
    sha256          varchar(64)  NOT NULL,
    created_at      timestamptz  NOT NULL DEFAULT now(),
    CHECK ((kind = 'PHOTO') = (file_id IS NOT NULL))
);
CREATE INDEX ix_evidence_incident ON incident_evidence (incident_id);
-- Evidence is added, never edited (only re-encrypted on key rotation). It goes only with its incident.
CREATE FUNCTION evidence_is_not_edited() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (to_jsonb(NEW) - 'details_enc') IS DISTINCT FROM (to_jsonb(OLD) - 'details_enc') THEN
        RAISE EXCEPTION 'incident evidence cannot be changed';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_evidence_no_update BEFORE UPDATE ON incident_evidence
    FOR EACH ROW EXECUTE FUNCTION evidence_is_not_edited();

-- Text messages to people without an account (referral invites). Written with the change that causes
-- them and sent afterwards. The number is encrypted and cleared once the message has gone.
CREATE TABLE sms_outbox (
    id              uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    created_by      uuid         REFERENCES users (id),
    phone_enc       text,
    message         varchar(200) NOT NULL,
    status          varchar(10)  NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'SENT', 'FAILED')),
    attempts        integer      NOT NULL DEFAULT 0,
    next_attempt_at timestamptz  NOT NULL DEFAULT now(),
    last_error      varchar(200),
    sent_at         timestamptz,
    created_at      timestamptz  NOT NULL DEFAULT now()
);
CREATE INDEX ix_sms_outbox_due ON sms_outbox (next_attempt_at) WHERE status = 'PENDING';

ALTER TABLE stored_files DROP CONSTRAINT chk_file_purpose;
ALTER TABLE stored_files ADD CONSTRAINT chk_file_purpose
    CHECK (purpose IN ('KYC', 'JOB_BEFORE', 'JOB_AFTER', 'EVIDENCE'));
