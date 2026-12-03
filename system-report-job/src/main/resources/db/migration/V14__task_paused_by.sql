ALTER TABLE tasks
    ADD COLUMN paused_by uuid,
    ADD COLUMN paused_at timestamptz;
