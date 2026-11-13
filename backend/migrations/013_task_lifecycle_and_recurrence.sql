-- P-32: Full task lifecycle (completion, cancellation, actual duration tracking, recurrence rules).
ALTER TYPE task_status ADD VALUE IF NOT EXISTS 'cancelled';

ALTER TABLE tasks_state_machine
    ADD COLUMN IF NOT EXISTS completed_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS cancelled_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS actual_duration_min INTEGER,
    ADD COLUMN IF NOT EXISTS completion_note TEXT,
    ADD COLUMN IF NOT EXISTS cancellation_reason TEXT,
    ADD COLUMN IF NOT EXISTS recurrence_rule VARCHAR(64);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conrelid = 'tasks_state_machine'::regclass AND conname = 'tasks_actual_duration_check'
    ) THEN
        ALTER TABLE tasks_state_machine ADD CONSTRAINT tasks_actual_duration_check CHECK (
            actual_duration_min IS NULL OR (actual_duration_min >= 1 AND actual_duration_min <= 480)
        );
    END IF;
END;
$$;
