-- Bulk data for the performance check (throwaway test DB only).
\set ON_ERROR_STOP on
CREATE TEMP TABLE c AS SELECT id FROM users WHERE role='CUSTOMER';
CREATE TEMP TABLE w AS SELECT user_id id FROM experts;
-- 20k extra customers
INSERT INTO users (id, phone_e164, full_name, role, status, created_at)
SELECT gen_random_uuid(), '+91'||(8000000000+g)::text, 'Bulk Customer '||g, 'CUSTOMER', 'ACTIVE', now() - (g||' minutes')::interval
FROM generate_series(1,20000) g;
INSERT INTO c SELECT id FROM users WHERE full_name LIKE 'Bulk Customer %';
-- 300k completed bookings spread over customers and the existing workers
INSERT INTO bookings (code, customer_id, service_title, kind, status, start_at, minutes, service_paise, original_paise,
  platform_fee_paise, tax_paise, total_paise, address_label, address_line1, address_line2, expert_id, check_in_code,
  check_out_code, paid_with, expert_pay_paise, completed_at, created_at, updated_at)
SELECT 'PX'||g, (SELECT id FROM c OFFSET (g % (SELECT count(*) FROM c)) LIMIT 1), 'Cleaning', 'INSTANT', 'COMPLETED',
  now() - (g||' minutes')::interval, 60, 14900, 14900, 1000, 925, 16825, 'Home', 'x', 'y',
  (SELECT id FROM w OFFSET (g % (SELECT count(*) FROM w)) LIMIT 1), '0000', '0000', 'WALLET', 12000,
  now() - (g||' minutes')::interval, now() - (g||' minutes')::interval, now() - (g||' minutes')::interval
FROM generate_series(1,300000) g;
ANALYZE;
SELECT count(*) FROM bookings;
