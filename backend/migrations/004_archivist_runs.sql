-- Successful/no-activity daily runs survive process restarts and coordinate API workers.
CREATE TABLE IF NOT EXISTS archivist_runs (
    user_id UUID NOT NULL REFERENCES user_persona_state(user_id) ON DELETE CASCADE,
    run_date DATE NOT NULL,
    completed_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    result JSONB NOT NULL,
    PRIMARY KEY (user_id, run_date)
);
