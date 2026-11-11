-- P-16: Terminal timer semantics without changing the shared study state machine.
ALTER TABLE tasks_state_machine ADD COLUMN IF NOT EXISTS timer_end_reason TEXT;
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = 'tasks_state_machine'::regclass
        AND conname = 'tasks_timer_end_check') THEN
        ALTER TABLE tasks_state_machine ADD CONSTRAINT tasks_timer_end_check CHECK (
            timer_end_reason IS NULL OR
            (timer_seconds IS NOT NULL AND status = 'completed' AND timer_end_reason IN ('cancelled', 'elapsed'))
        );
    END IF;
END;
$$;
