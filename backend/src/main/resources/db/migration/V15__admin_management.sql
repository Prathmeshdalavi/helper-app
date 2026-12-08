-- Admin management: two more roles, a waiting time before a fresh login may approve, cities that no
-- longer need a code change, a protected audit log and indexes for the admin lists. No row changes.

ALTER TABLE admin_accounts DROP CONSTRAINT admin_accounts_admin_role_check;
ALTER TABLE admin_accounts ADD CONSTRAINT admin_accounts_admin_role_check CHECK (admin_role IN
    ('SUPER_ADMIN', 'OPERATIONS', 'FINANCE', 'VERIFICATION', 'SUPPORT', 'MARKETING', 'AUDITOR'));

-- Set when another administrator creates a login or resets its credentials, so one person cannot
-- immediately approve their own change through a second login.
ALTER TABLE admin_accounts ADD COLUMN approvals_blocked_until timestamptz;

ALTER TABLE service_zones DROP CONSTRAINT service_zones_city_check;
ALTER TABLE service_zones ALTER COLUMN city TYPE varchar(40);
ALTER TABLE service_zones ADD CONSTRAINT service_zones_city_check CHECK (length(btrim(city)) >= 2);

CREATE FUNCTION audit_log_is_append_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'The audit log cannot be changed';
END $$;

CREATE TRIGGER trg_audit_log_append_only BEFORE UPDATE OR DELETE ON audit_log
    FOR EACH ROW EXECUTE FUNCTION audit_log_is_append_only();

CREATE INDEX ix_admin_bookings_created ON bookings (created_at DESC);
CREATE INDEX ix_admin_bookings_status ON bookings (status, created_at DESC);
CREATE INDEX ix_admin_users_role ON users (role, created_at DESC);
CREATE INDEX ix_admin_payments_created ON payments (created_at DESC);
CREATE INDEX ix_admin_refunds_created ON refunds (created_at DESC);
CREATE INDEX ix_admin_payouts_created ON payouts (created_at DESC);
CREATE INDEX ix_admin_audit_created ON audit_log (created_at DESC);
CREATE INDEX ix_admin_ledger_created ON ledger_journals (created_at DESC);
