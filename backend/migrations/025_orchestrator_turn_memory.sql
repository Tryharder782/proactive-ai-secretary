-- P-73: Bounded short-lived conversation window on orchestrator_sessions (max 4 turns)
-- so direct generate_content turns preserve short follow-up context across PC/GCP nodes.
ALTER TABLE orchestrator_sessions
    ADD COLUMN IF NOT EXISTS turn_history JSONB NOT NULL DEFAULT '[]'::jsonb;
