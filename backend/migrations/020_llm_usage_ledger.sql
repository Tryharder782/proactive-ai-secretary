-- Append-only P-18 migration: 0-token per-request Gemini usage, latency, and USD cost ledger.
-- Never injects conversation history, screenshots, audio, or row payloads into default LLM prompts.

CREATE TABLE IF NOT EXISTS llm_usage_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES user_persona_state(user_id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    purpose VARCHAR(48) NOT NULL,
    endpoint VARCHAR(96) NOT NULL,
    configured_model VARCHAR(80) NOT NULL,
    reported_model VARCHAR(80),
    modality VARCHAR(32) NOT NULL DEFAULT 'text',
    outcome VARCHAR(24) NOT NULL DEFAULT 'completed',
    latency_ms INTEGER CHECK (latency_ms IS NULL OR latency_ms >= 0),
    tools_invoked TEXT[] NOT NULL DEFAULT '{}',
    request_id VARCHAR(128),
    session_id VARCHAR(128),
    round_index INTEGER NOT NULL DEFAULT 1 CHECK (round_index >= 1),
    input_tokens INTEGER CHECK (input_tokens IS NULL OR input_tokens >= 0),
    cached_tokens INTEGER CHECK (cached_tokens IS NULL OR cached_tokens >= 0),
    output_tokens INTEGER CHECK (output_tokens IS NULL OR output_tokens >= 0),
    estimated_cost_usd NUMERIC(14, 8) CHECK (estimated_cost_usd IS NULL OR estimated_cost_usd >= 0),
    pricing_status VARCHAR(32) NOT NULL DEFAULT 'unknown_model_price',
    price_version VARCHAR(32) NOT NULL DEFAULT '2026-11-28-v1',
    price_snapshot JSONB NOT NULL DEFAULT '{}'::jsonb
);

CREATE INDEX IF NOT EXISTS idx_llm_usage_events_user_created
    ON llm_usage_events (user_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_llm_usage_events_user_purpose_created
    ON llm_usage_events (user_id, purpose, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_llm_usage_events_user_model_created
    ON llm_usage_events (user_id, configured_model, created_at DESC);
