-- Versioned business configuration, booking terms snapshots and zone boundaries.
-- Additive: no row, column or identifier is removed. The booking total check is widened to include
-- travel charges, which are zero for every existing row.

CREATE TABLE config_versions (
    id             uuid          PRIMARY KEY DEFAULT gen_random_uuid(),
    version_no     bigint        GENERATED ALWAYS AS IDENTITY UNIQUE,
    setting_key    varchar(80)   NOT NULL,
    location_type  varchar(8)    CHECK (location_type IN ('CITY', 'ZONE')),
    location_ref   varchar(60),
    service_type   varchar(8)    CHECK (service_type IN ('CATEGORY', 'SERVICE')),
    service_ref    varchar(80),
    worker_type    varchar(8)    CHECK (worker_type IN ('LEVEL', 'WORKER')),
    worker_ref     varchar(40),
    value          varchar(2000),              -- NULL removes the override at this scope
    previous_value varchar(2000),              -- what was in force at this scope when approved
    status         varchar(16)   NOT NULL CHECK (status IN
        ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'REJECTED', 'WITHDRAWN')),
    sensitive      boolean       NOT NULL,
    reason         varchar(300)  NOT NULL CHECK (length(trim(reason)) > 0),
    effective_from timestamptz,
    created_by     uuid          NOT NULL REFERENCES users (id),
    created_at     timestamptz   NOT NULL DEFAULT now(),
    submitted_at   timestamptz,
    decided_by     uuid          REFERENCES users (id),
    decided_at     timestamptz,
    decision_note  varchar(300),
    frontend_ready_confirmed boolean NOT NULL DEFAULT false,
    rollback_of    uuid          REFERENCES config_versions (id),
    CHECK ((location_type IS NULL) = (location_ref IS NULL)),
    CHECK ((service_type IS NULL) = (service_ref IS NULL)),
    CHECK ((worker_type IS NULL) = (worker_ref IS NULL)),
    CHECK (status <> 'APPROVED' OR (decided_by IS NOT NULL AND decided_at IS NOT NULL
           AND effective_from IS NOT NULL AND effective_from >= decided_at)),
    -- Maker-checker: a sensitive change needs a second person.
    CONSTRAINT chk_config_two_people CHECK (NOT (sensitive AND status = 'APPROVED' AND decided_by = created_by))
);
CREATE INDEX ix_config_active ON config_versions (setting_key, effective_from DESC) WHERE status = 'APPROVED';
-- One open proposal per setting and scope, so two people cannot queue conflicting changes.
CREATE UNIQUE INDEX uq_config_one_pending ON config_versions (setting_key, coalesce(location_type, ''),
    coalesce(location_ref, ''), coalesce(service_type, ''), coalesce(service_ref, ''),
    coalesce(worker_type, ''), coalesce(worker_ref, '')) WHERE status = 'PENDING_APPROVAL';

-- History cannot be rewritten: nothing is deleted, what was proposed never changes after the draft
-- stage, and a decided row is final.
CREATE FUNCTION config_history_is_protected() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'configuration history cannot be deleted';
    END IF;
    IF OLD.status IN ('APPROVED', 'REJECTED', 'WITHDRAWN') THEN
        RAISE EXCEPTION 'a decided configuration version cannot change';
    END IF;
    IF (NEW.setting_key, NEW.value, NEW.sensitive, NEW.created_by, NEW.reason,
        NEW.location_type, NEW.location_ref, NEW.service_type, NEW.service_ref, NEW.worker_type, NEW.worker_ref)
       IS DISTINCT FROM
       (OLD.setting_key, OLD.value, OLD.sensitive, OLD.created_by, OLD.reason,
        OLD.location_type, OLD.location_ref, OLD.service_type, OLD.service_ref, OLD.worker_type, OLD.worker_ref) THEN
        RAISE EXCEPTION 'a configuration proposal cannot be edited; withdraw it and create another';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_config_history BEFORE UPDATE OR DELETE ON config_versions
    FOR EACH ROW EXECUTE FUNCTION config_history_is_protected();

-- The lifecycle as people read it. SCHEDULED, ACTIVE and SUPERSEDED follow from time, so no job has to
-- flip them and every application instance agrees.
CREATE VIEW config_version_states AS
SELECT v.*,
       CASE
           WHEN v.status <> 'APPROVED' THEN v.status
           WHEN v.effective_from > clock_timestamp() THEN 'SCHEDULED'
           WHEN EXISTS (SELECT 1 FROM config_versions n
                         WHERE n.status = 'APPROVED' AND n.setting_key = v.setting_key AND n.effective_from <= clock_timestamp()
                           AND (n.effective_from, n.version_no) > (v.effective_from, v.version_no)
                           AND n.location_type IS NOT DISTINCT FROM v.location_type
                           AND n.location_ref IS NOT DISTINCT FROM v.location_ref
                           AND n.service_type IS NOT DISTINCT FROM v.service_type
                           AND n.service_ref IS NOT DISTINCT FROM v.service_ref
                           AND n.worker_type IS NOT DISTINCT FROM v.worker_type
                           AND n.worker_ref IS NOT DISTINCT FROM v.worker_ref) THEN 'SUPERSEDED'
           ELSE 'ACTIVE'
       END AS state
  FROM config_versions v;

-- What was agreed when the booking was made: price breakdown, pay terms and cancellation policy.
ALTER TABLE bookings ADD COLUMN terms_snapshot text;
ALTER TABLE bookings ADD COLUMN travel_paise integer NOT NULL DEFAULT 0 CHECK (travel_paise >= 0);
ALTER TABLE bookings DROP CONSTRAINT chk_booking_total;
ALTER TABLE bookings ADD CONSTRAINT chk_booking_total
    CHECK (total_paise = service_paise + platform_fee_paise + travel_paise + tax_paise);

CREATE FUNCTION booking_terms_are_frozen() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.terms_snapshot IS NOT NULL AND NEW.terms_snapshot IS DISTINCT FROM OLD.terms_snapshot THEN
        RAISE EXCEPTION 'booking terms cannot change';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_booking_terms BEFORE UPDATE OF terms_snapshot ON bookings
    FOR EACH ROW EXECUTE FUNCTION booking_terms_are_frozen();

-- An individual service may be placed under a category. Nothing is mapped until operations decides.
ALTER TABLE extra_services ADD COLUMN category_id uuid REFERENCES service_categories (id);

-- A drawn boundary (GeoJSON Polygon) replaces the circle when present. Seeded circles stay provisional.
ALTER TABLE service_zones ADD COLUMN boundary_geojson text;
ALTER TABLE service_zones ADD COLUMN boundary_status varchar(12) NOT NULL DEFAULT 'PROVISIONAL'
    CHECK (boundary_status IN ('PROVISIONAL', 'APPROVED'));
