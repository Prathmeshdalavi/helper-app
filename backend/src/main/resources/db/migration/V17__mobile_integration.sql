-- Step 8. Additive only: one new table and new nullable columns.

-- Extra time that waits for the expert's answer, used only while
-- visit.extension-approval-required is on. Nothing is charged before approval.
CREATE TABLE extension_requests (
    id          uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    booking_id  uuid        NOT NULL REFERENCES bookings (id) ON DELETE CASCADE,
    minutes     integer     NOT NULL CHECK (minutes > 0),
    price_paise integer     NOT NULL CHECK (price_paise >= 0),
    status      varchar(10) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'APPROVED', 'DECLINED', 'USED', 'WITHDRAWN')),
    created_at  timestamptz NOT NULL DEFAULT now(),
    decided_at  timestamptz
);
CREATE UNIQUE INDEX uq_extension_open ON extension_requests (booking_id) WHERE status IN ('PENDING', 'APPROVED');
CREATE INDEX ix_extension_booking ON extension_requests (booking_id, created_at DESC);

-- Who has seen a safety alert and who escalated it.
ALTER TABLE safety_events ADD COLUMN acknowledged_at timestamptz;
ALTER TABLE safety_events ADD COLUMN acknowledged_by uuid REFERENCES users (id);
ALTER TABLE safety_events ADD COLUMN escalated_at timestamptz;
ALTER TABLE safety_events ADD COLUMN escalated_by uuid REFERENCES users (id);
ALTER TABLE safety_events ADD COLUMN escalation_note varchar(300);
