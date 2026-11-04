-- Bind client-visible Interactions IDs to the authenticated owner for short-lived continuation.
CREATE TABLE IF NOT EXISTS orchestrator_sessions (
    interaction_id TEXT PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES user_persona_state(user_id) ON DELETE CASCADE,
    expires_at TIMESTAMPTZ NOT NULL DEFAULT (NOW() + INTERVAL '1 hour')
);
CREATE INDEX IF NOT EXISTS idx_orchestrator_sessions_expiry ON orchestrator_sessions(expires_at);
