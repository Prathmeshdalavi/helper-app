-- Separate database roles. Run once, as a superuser, connected to the application database:
--   psql -v db=helper_app -v owner_pw=... -v app_pw=... -v readonly_pw=... -f database/roles.sql
-- It creates roles and grants only; it does not change or move any data.
-- Tables already created by another user keep that owner: transfer them deliberately before
-- switching Flyway to helper_migrator (see docs/local-setup.md).

CREATE ROLE helper_migrator LOGIN PASSWORD :'owner_pw';
CREATE ROLE helper_service  LOGIN PASSWORD :'app_pw';
CREATE ROLE helper_readonly LOGIN PASSWORD :'readonly_pw';

GRANT CONNECT ON DATABASE :"db" TO helper_migrator, helper_service, helper_readonly;
GRANT USAGE, CREATE ON SCHEMA public TO helper_migrator;
GRANT USAGE ON SCHEMA public TO helper_service, helper_readonly;

-- Existing objects.
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO helper_service;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO helper_service;
GRANT SELECT ON ALL TABLES IN SCHEMA public TO helper_readonly;

-- Objects that future migrations create.
ALTER DEFAULT PRIVILEGES FOR ROLE helper_migrator IN SCHEMA public
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO helper_service;
ALTER DEFAULT PRIVILEGES FOR ROLE helper_migrator IN SCHEMA public
    GRANT USAGE, SELECT ON SEQUENCES TO helper_service;
ALTER DEFAULT PRIVILEGES FOR ROLE helper_migrator IN SCHEMA public
    GRANT SELECT ON TABLES TO helper_readonly;

-- The read-only role is for reporting: keep it away from secrets and personal documents.
REVOKE SELECT ON otp_challenges, refresh_tokens, admin_accounts, admin_sessions, payout_accounts,
    stored_files, device_tokens, emergency_contacts, chat_messages, trip_shares, expert_references,
    expert_onboarding, nominees, location_history, incident_evidence, sms_outbox FROM helper_readonly;
