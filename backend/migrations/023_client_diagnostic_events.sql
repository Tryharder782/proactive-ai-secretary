-- Persistent owner/tester client crash and error telemetry (0 prompt tokens at rest).
CREATE TABLE IF NOT EXISTS client_diagnostic_events (
    id BIGSERIAL PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES user_persona_state(user_id) ON DELETE CASCADE,
    source VARCHAR(64) NOT NULL,
    level VARCHAR(16) NOT NULL CHECK (level IN ('info', 'warning', 'error')),
    code VARCHAR(64) NOT NULL,
    message TEXT NOT NULL,
    details TEXT,
    device_info VARCHAR(256),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_client_diag_user_created
    ON client_diagnostic_events (user_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_client_diag_level_created
    ON client_diagnostic_events (level, created_at DESC);
