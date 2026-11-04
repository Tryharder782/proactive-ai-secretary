-- One current generation per routine task; finished drafts stay private behind the API.
CREATE TABLE IF NOT EXISTS homework_jobs (
    task_id UUID PRIMARY KEY REFERENCES tasks_state_machine(id) ON DELETE CASCADE,
    generation_id UUID NOT NULL,
    status TEXT NOT NULL CHECK (status IN ('queued', 'running', 'ready', 'failed')),
    attempts INT NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    error_code TEXT,
    artifact_key TEXT,
    request_payload JSONB NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CHECK (status <> 'ready' OR artifact_key IS NOT NULL)
);
