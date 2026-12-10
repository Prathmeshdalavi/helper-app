-- Integrity found missing in the Step 6 audit. Additive only: no row is changed or removed.
-- Each rule is added NOT VALID, so it protects every new write even if an old row breaks it,
-- and is then validated when the existing data allows.

ALTER TABLE earning_entries ADD CONSTRAINT fk_earning_entries_payout
    FOREIGN KEY (payout_id) REFERENCES payouts (id) NOT VALID;

ALTER TABLE bookings ADD CONSTRAINT ck_bookings_outcome_money CHECK (
    coalesce(cancel_fee_paise, 0) >= 0 AND coalesce(refund_paise, 0) >= 0 AND coalesce(expert_pay_paise, 0) >= 0) NOT VALID;

DO $$
DECLARE
    t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['bookings', 'location_history', 'safety_events', 'zone_waitlist', 'hospitals'] LOOP
        EXECUTE format('ALTER TABLE %I ADD CONSTRAINT %I CHECK ((latitude IS NULL OR latitude BETWEEN -90 AND 90) '
            || 'AND (longitude IS NULL OR longitude BETWEEN -180 AND 180)) NOT VALID', t, 'ck_' || t || '_coordinates');
    END LOOP;
END $$;

DO $$
DECLARE
    c record;
BEGIN
    FOR c IN SELECT conrelid::regclass AS tab, conname FROM pg_constraint
             WHERE NOT convalidated AND connamespace = current_schema()::regnamespace
               AND (conname = 'fk_earning_entries_payout' OR conname = 'ck_bookings_outcome_money'
                    OR conname LIKE 'ck\_%\_coordinates') LOOP
        BEGIN
            EXECUTE format('ALTER TABLE %s VALIDATE CONSTRAINT %I', c.tab, c.conname);
        EXCEPTION WHEN check_violation OR foreign_key_violation THEN
            RAISE WARNING 'Old rows break %; it applies to new writes only. Review them.', c.conname;
        END;
    END LOOP;
END $$;

-- Money history is never rewritten. Corrections are new rows.
CREATE FUNCTION money_history_is_kept() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '% rows cannot be changed or removed', TG_TABLE_NAME;
END $$;

CREATE TRIGGER trg_wallet_entries_append_only BEFORE UPDATE OR DELETE ON wallet_entries
    FOR EACH ROW EXECUTE FUNCTION money_history_is_kept();
CREATE TRIGGER trg_payments_no_delete BEFORE DELETE ON payments
    FOR EACH ROW EXECUTE FUNCTION money_history_is_kept();
CREATE TRIGGER trg_refunds_no_delete BEFORE DELETE ON refunds
    FOR EACH ROW EXECUTE FUNCTION money_history_is_kept();
CREATE TRIGGER trg_payouts_no_delete BEFORE DELETE ON payouts
    FOR EACH ROW EXECUTE FUNCTION money_history_is_kept();

-- The one removal the application makes: releasing the amount held for a payout that failed.
CREATE FUNCTION earning_entry_is_kept() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' AND OLD.type = 'EARLY_PAYOUT'
            AND EXISTS (SELECT 1 FROM payouts p WHERE p.id = OLD.payout_id AND p.status = 'failed') THEN
        RETURN OLD;
    END IF;
    RAISE EXCEPTION 'earning_entries rows cannot be changed or removed';
END $$;

CREATE TRIGGER trg_earning_entries_kept BEFORE UPDATE OR DELETE ON earning_entries
    FOR EACH ROW EXECUTE FUNCTION earning_entry_is_kept();

CREATE INDEX ix_wallet_entries_booking ON wallet_entries (booking_id) WHERE booking_id IS NOT NULL;
CREATE INDEX ix_refunds_booking ON refunds (booking_id);
CREATE INDEX ix_ledger_journals_booking ON ledger_journals (booking_id);
CREATE INDEX ix_complaints_user ON complaints (user_id);
CREATE INDEX ix_safety_events_booking ON safety_events (booking_id);
CREATE INDEX ix_earning_entries_payout ON earning_entries (payout_id) WHERE payout_id IS NOT NULL;

-- Whether a drawn zone outline (GeoJSON Polygon) covers a point, so that offering work follows the
-- same outline as booking does, with or without PostGIS. Even-odd rule: holes are excluded.
CREATE FUNCTION zone_outline_covers(outline text, lat double precision, lon double precision)
    RETURNS boolean LANGUAGE sql IMMUTABLE STRICT AS $$
    SELECT count(*) FILTER (WHERE CASE WHEN (y1 > lat) <> (y2 > lat)
                                       THEN lon < (x2 - x1) * (lat - y1) / (y2 - y1) + x1
                                       ELSE false END) % 2 = 1
      FROM (SELECT (p.v ->> 0)::double precision AS x1, (p.v ->> 1)::double precision AS y1,
                   lead((p.v ->> 0)::double precision) OVER ring_order AS x2,
                   lead((p.v ->> 1)::double precision) OVER ring_order AS y2
              FROM jsonb_array_elements(outline::jsonb -> 'coordinates') WITH ORDINALITY AS r(ring, n),
                   jsonb_array_elements(r.ring) WITH ORDINALITY AS p(v, i)
            WINDOW ring_order AS (PARTITION BY r.n ORDER BY p.i)) AS edges
     WHERE x2 IS NOT NULL
$$;
