ALTER TABLE event_settings
    ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0;

COMMENT ON COLUMN event_settings.version IS
    'Optimistic-lock version used to reject conflicting event status updates';
