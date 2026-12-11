ALTER TABLE attachments
    ADD COLUMN cleanup_retry_at timestamptz,
    ADD CONSTRAINT attachments_cleanup_unclaimed CHECK (cleanup_retry_at IS NULL OR claimed_at IS NULL);

CREATE INDEX attachments_cleanup_candidates_idx
    ON attachments ((COALESCE(cleanup_retry_at, created_at)), id)
    WHERE claimed_at IS NULL AND object_key LIKE 'photos/%';
