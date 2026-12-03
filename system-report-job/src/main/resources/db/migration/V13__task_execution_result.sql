ALTER TABLE task_execution_history
    ADD COLUMN status VARCHAR(20),
    ADD COLUMN trigger_source VARCHAR(20) NOT NULL DEFAULT 'SCHEDULED',
    ADD COLUMN triggered_by UUID,
    ADD COLUMN request_id VARCHAR(64),
    ADD COLUMN instance_id VARCHAR(200),
    ADD COLUMN result_summary JSONB,
    ADD COLUMN error_type VARCHAR(255),
    ADD COLUMN error_detail TEXT;

UPDATE task_execution_history
SET status = CASE WHEN exception_message IS NULL THEN 'SUCCEEDED' ELSE 'FAILED' END;

ALTER TABLE task_execution_history
    ALTER COLUMN status SET NOT NULL,
    ADD CONSTRAINT ck_task_execution_history_status
        CHECK (status IN ('RUNNING', 'SUCCEEDED', 'FAILED', 'SKIPPED', 'ABANDONED')),
    ADD CONSTRAINT ck_task_execution_history_trigger_source
        CHECK (trigger_source IN ('SCHEDULED', 'MANUAL'));

CREATE INDEX idx_teh_task_start ON task_execution_history (task_id, start_time DESC);
CREATE INDEX idx_teh_status_start ON task_execution_history (status, start_time DESC);
CREATE INDEX idx_teh_start ON task_execution_history (start_time DESC);
