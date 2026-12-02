-- Append-only P-62 migration: store bounded prompt/reply previews and sanitized tool details per LLM call.
-- Zero tokens at rest in default LLM prompts; used only for Analytics & Turn History endpoints.

ALTER TABLE llm_usage_events
    ADD COLUMN IF NOT EXISTS input_preview TEXT;

ALTER TABLE llm_usage_events
    ADD COLUMN IF NOT EXISTS output_preview TEXT;

ALTER TABLE llm_usage_events
    ADD COLUMN IF NOT EXISTS tool_details JSONB NOT NULL DEFAULT '[]'::jsonb;

CREATE INDEX IF NOT EXISTS idx_llm_usage_events_user_request
    ON llm_usage_events (user_id, request_id)
    WHERE request_id IS NOT NULL;
