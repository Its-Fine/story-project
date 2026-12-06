ALTER TABLE event_settings
    ADD COLUMN IF NOT EXISTS status VARCHAR(32);

UPDATE event_settings
SET status = CASE
    WHEN applications_closed THEN 'APPLICATIONS_CLOSED'
    ELSE 'APPLICATIONS_OPEN'
END
WHERE status IS NULL;

ALTER TABLE event_settings
    ALTER COLUMN status SET DEFAULT 'APPLICATIONS_OPEN',
    ALTER COLUMN status SET NOT NULL;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM pg_constraint
        WHERE conname = 'chk_event_settings_status'
    ) THEN
        ALTER TABLE event_settings
            ADD CONSTRAINT chk_event_settings_status
            CHECK (status IN ('DRAFT', 'APPLICATIONS_OPEN', 'APPLICATIONS_CLOSED', 'FINISHED'));
    END IF;
END
$$;

COMMENT ON COLUMN event_settings.status IS
    'Overall contest lifecycle: draft, accepting applications, judging, or finished';
