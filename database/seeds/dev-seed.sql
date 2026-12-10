-- Local development sample data. Never run against staging or production.
-- Safe to run more than once; it only inserts.
INSERT INTO hospitals (name, area, latitude, longitude) VALUES
 ('Sample City Hospital', 'Koramangala', 12.9352, 77.6245),
 ('Sample Care Clinic', 'HSR Layout', 12.9116, 77.6474),
 ('Sample General Hospital', 'Indiranagar', 12.9784, 77.6408)
ON CONFLICT (name, area) DO NOTHING;

INSERT INTO overtime_slots (day, start_time, end_time, pay_paise, capacity) VALUES
 (current_date + 1, '18:00', '21:00', 45000, 5),
 (current_date + 2, '07:00', '10:00', 50000, 5)
ON CONFLICT (day, start_time, end_time) DO NOTHING;

INSERT INTO announcements (kind, title, body)
SELECT 'info', 'Sample announcement', 'This row comes from the local development seed.'
WHERE NOT EXISTS (SELECT 1 FROM announcements WHERE title = 'Sample announcement');
