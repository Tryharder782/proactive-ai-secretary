-- Durable claims fence late workers and retain the generation's retry budget across restarts.
ALTER TABLE homework_jobs ADD COLUMN IF NOT EXISTS lease_token UUID;
ALTER TABLE homework_jobs ADD COLUMN IF NOT EXISTS lease_expires_at TIMESTAMPTZ;
ALTER TABLE homework_jobs ADD COLUMN IF NOT EXISTS attempt_limit INT NOT NULL DEFAULT 3 CHECK (attempt_limit BETWEEN 1 AND 5);
ALTER TABLE homework_jobs ADD COLUMN IF NOT EXISTS model_interaction_id TEXT;
CREATE INDEX IF NOT EXISTS idx_homework_recovery ON homework_jobs(status, lease_expires_at, updated_at)
    WHERE status IN ('queued','running');
