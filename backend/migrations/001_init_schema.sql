-- =============================================================================
-- STAGE 1: PRODUCTION DATABASE SCHEMA (PostgreSQL 16+ / Supabase + pgvector)
-- Target: Proactive AI Life-Manager & Escalation Engine (Nov 2026 Stack)
-- Architecture: 3-Layer Zero-Context-Bloat State Machine
-- =============================================================================

-- 1. EXTENSIONS
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";
CREATE EXTENSION IF NOT EXISTS "vector";
-- Note: pg_cron omitted because pgvector/pgvector:pg16 does not ship it (see ADR-003 / ticket B-13).

-- 2. CUSTOM ENUM TYPES
DO $$ BEGIN
    CREATE TYPE task_category AS ENUM (
        'study_exam',     -- Hard live sprint required (45-60m, Pareto 20/80)
        'study_routine',  -- Delegatable homework ("халтура" -> background AI worker)
        'life',           -- Personal chores, health, errands
        'project'         -- Deep work / coding / engineering tasks
    );
EXCEPTION WHEN duplicate_object THEN null; END $$;

DO $$ BEGIN
    CREATE TYPE task_status AS ENUM (
        'pending',        -- Scheduled, waiting for trigger
        'in_progress',    -- User is actively working or in a Subagent session
        'snoozed',        -- User negotiated a delay via voice
        'delegated',      -- Handed off to background AI worker (study_routine)
        'completed',      -- Done
        'failed_abandoned'-- Ignored past deadline, logged for Nightly Archivist
    );
EXCEPTION WHEN duplicate_object THEN null; END $$;

DO $$ BEGIN
    CREATE TYPE escalation_level AS ENUM (
        'soft_push',      -- Level 1: Standard Android notification + short TTS ping
        'voice_nag',      -- Level 2: Overlay + TTS confrontation + auto-mic listen
        'fullscreen_lock' -- Level 3: FullScreenIntent over games/video + live 2-way voice negotiation
    );
EXCEPTION WHEN duplicate_object THEN null; END $$;

-- =============================================================================
-- LAYER 1: USER PERSONA STATE (Core Profile ~250-400 tokens)
-- Cached in Orchestrator prefix via Gemini Implicit Caching
-- =============================================================================
CREATE TABLE IF NOT EXISTS user_persona_state (
    user_id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    schema_version INT NOT NULL DEFAULT 1,

    -- Compact JSONB state injected into Orchestrator system prompt
    persona_payload JSONB NOT NULL DEFAULT '{
        "identity_summary": {
            "archetype": "Pragmatic builder / chronic night-procrastinator",
            "communication_style": "Direct, sarcastic, zero fluff, dark humor allowed, hates corporate politeness",
            "language": "ru",
            "Study_style": "High-tempo blitz questions, Pareto 20/80, error-driven drills, no long theoretical lectures"
        },
        "priority_matrix": {
            "study_routine": "ALWAYS delegate to background AI worker (gemini-3.8-flash) to draft solutions; user only reviewsfor 5 mins.",
            "study_exam": "NEVER let user skip. Schedule 45-60 min live sprints with gemini-4-argon tutor. Enforce Pareto 20/80.",
            "project": "Protect deep work blocks before 21:00; block distractions.",
            "life": "Batch low-energy chores into afternoon slumps."
        },
        "energy_and_procrastination_patterns": {
            "peak_focus_windows": ["11:00-14:00", "18:30-21:30"],
            "danger_zones": ["After 22:00 user drains out and doomscrolls; hard tasks scheduled after 22:30 have 85% snooze rate"],
            "excuse_triggers": [
                {
                    "pattern": "устал после пар / вообще никакой / мертвый",
                    "action": "Grant max 90-120 min recovery, then force fullscreen_lock with a 15-min minimum fallback_action"
                },
                {
                    "pattern": "сделаю завтра утром перед парой",
                    "action": "Reject excuse immediately; remind user of past 4 AM panic failures"
                }
            ]
        },
        "current_resistance_level": 3
    }'::jsonb,

    -- Check constraint to enforce resistance scale 1..5
    CONSTRAINT chk_resistance_level CHECK (
        (persona_payload->>'current_resistance_level')::int BETWEEN 1 AND 5
    )
);

-- =============================================================================
-- LAYER 2: TASKS STATE MACHINE (Active Daily Slice ~150-300 tokens)
-- Only active tasks for today/tomorrow are serialized into Orchestrator prompt
-- =============================================================================
CREATE TABLE IF NOT EXISTS tasks_state_machine (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    user_id UUID NOT NULL REFERENCES user_persona_state(user_id) ON DELETE CASCADE,
    title VARCHAR(255) NOT NULL,
    description TEXT,
    category task_category NOT NULL,
    status task_status NOT NULL DEFAULT 'pending',

    -- Scheduling & Duration
    scheduled_at TIMESTAMPTZ NOT NULL,
    deadline TIMESTAMPTZ,
    duration_min INT NOT NULL DEFAULT 45 CHECK (duration_min > 0 AND duration_min <= 240),

    -- Escalation & Anti-Procrastination Mechanics
    escalation_level escalation_level NOT NULL DEFAULT 'soft_push',
    snooze_count INT NOT NULL DEFAULT 0,
    excuse_history JSONB NOT NULL DEFAULT '[]'::jsonb, -- Array of: {"timestamp": "...", "excuse": "...", "granted_min": 120}
    fallback_action TEXT, -- Minimum non-negotiable action if user has 0 energy (e.g., "15-min blitz on BGP & OSPF only")

    -- Delegation & Subagent tracking
    delegatable_to_ai BOOLEAN NOT NULL DEFAULT FALSE,
    ai_worker_artifact_url TEXT, -- Link/path to drafted homework if category = 'study_routine'
    subagent_result_summary JSONB, -- Final JSON report from gemini-4-argon (e.g., {"mastery_score": 82, "weak_spots": [...]})

    -- Server-side Interactions API session tracking (short-lived)
    active_interaction_id VARCHAR(128),

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_tasks_active_window ON tasks_state_machine (user_id, status, scheduled_at)
WHERE status IN ('pending', 'in_progress', 'snoozed', 'delegated');

-- =============================================================================
-- STUDY MATERIALS CACHE REGISTRY (For Gemini 4 Argon 95% Implicit Prefix Cache)
-- =============================================================================
CREATE TABLE IF NOT EXISTS study_materials_registry (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    user_id UUID NOT NULL REFERENCES user_persona_state(user_id) ON DELETE CASCADE,
    subject_tag VARCHAR(100) NOT NULL, -- e.g., "Компьютерные сети"
    title VARCHAR(255) NOT NULL,
    canonical_prefix_content TEXT NOT NULL, -- Deterministic text prefix for 95% Implicit Caching hit
    token_estimate INT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_study_materials_subject ON study_materials_registry (user_id, subject_tag);

-- =============================================================================
-- LAYER 3: EPISODIC LOGS & COLD ARCHIVE (0 Tokens at rest, pgvector enabled)
-- Queried ONLY on-demand via `search_memory` or processed at 03:00 AM by Archivist
-- =============================================================================
CREATE TABLE IF NOT EXISTS episodic_logs (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    user_id UUID NOT NULL REFERENCES user_persona_state(user_id) ON DELETE CASCADE,
    task_id UUID REFERENCES tasks_state_machine(id) ON DELETE SET NULL,
    event_type VARCHAR(64) NOT NULL, -- 'voice_command', 'task_snoozed', 'alarm_ignored', 'subagent_completed', 'homework_drafted'
    raw_transcript TEXT,             -- User's verbatim voice input or excuse
    system_action_taken JSONB,       -- Tool calls executed or state transitions
    embedding vector(768),           -- text-embedding-004 / Gemini embedding vector (768d)
    consolidated_by_archivist BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- HNSW index for fast cosine similarity search in `search_memory(query)`
CREATE INDEX idx_episodic_logs_embedding ON episodic_logs
USING hnsw (embedding vector_cosine_ops)
WITH (m = 16, ef_construction = 64);

CREATE INDEX idx_episodic_unconsolidated ON episodic_logs (user_id, created_at)
WHERE consolidated_by_archivist = FALSE;

-- =============================================================================
-- HELPER FUNCTIONS: TOKEN-OPTIMIZED CONTEXT SNAPSHOT & VECTOR SEARCH
-- =============================================================================

-- 1. Returns ultra-compact JSON slice (~150-300 tokens) of today + tomorrow tasks
CREATE OR REPLACE FUNCTION get_active_tasks_slice(p_user_id UUID, p_now TIMESTAMPTZ DEFAULT NOW())
RETURNS JSONB
LANGUAGE sql
STABLE
AS $$
    SELECT COALESCE(
        jsonb_agg(
            jsonb_build_object(
                'id', t.id,
                'title', t.title,
                'cat', t.category,
                'st', t.status,
                'at', to_char(t.scheduled_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI"Z"'),
                'dur_m', t.duration_min,
                'esc', t.escalation_level,
                'snoozes', t.snooze_count,
                'last_excuse', CASE
                    WHEN jsonb_array_length(t.excuse_history) > 0
                    THEN t.excuse_history->(jsonb_array_length(t.excuse_history) - 1)->>'excuse'
                    ELSE NULL
                END,
                'fallback', t.fallback_action,
                'ai_ready', (t.ai_worker_artifact_url IS NOT NULL)
            ) ORDER BY t.scheduled_at ASC
        ),
        '[]'::jsonb
    )
    FROM tasks_state_machine t
    WHERE t.user_id = p_user_id
      AND t.status IN ('pending', 'in_progress', 'snoozed', 'delegated')
      AND t.scheduled_at <= (p_now + INTERVAL '36 hours');
$$;

-- 2. Semantic memory search for `search_memory(query)` tool
CREATE OR REPLACE FUNCTION search_episodic_memory(
    p_user_id UUID,
    p_query_embedding vector(768),
    p_limit INT DEFAULT 5,
    p_min_similarity FLOAT DEFAULT 0.65
)
RETURNS TABLE (
    log_id UUID,
    event_type VARCHAR(64),
    raw_transcript TEXT,
    system_action_taken JSONB,
    similarity FLOAT,
    created_at TIMESTAMPTZ
)
LANGUAGE sql
STABLE
AS $$
    SELECT
        e.id AS log_id,
        e.event_type,
        e.raw_transcript,
        e.system_action_taken,
        1 - (e.embedding <=> p_query_embedding) AS similarity,
        e.created_at
    FROM episodic_logs e
    WHERE e.user_id = p_user_id
      AND e.embedding IS NOT NULL
      AND (1 - (e.embedding <=> p_query_embedding)) >= p_min_similarity
    ORDER BY e.embedding <=> p_query_embedding ASC
    LIMIT p_limit;
$$;

-- 3. Auto-update `updated_at` trigger
CREATE OR REPLACE FUNCTION trigger_set_timestamp()
RETURNS TRIGGER AS $$
BEGIN
    NEW.updated_at = NOW();
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER set_timestamp_persona
BEFORE UPDATE ON user_persona_state
FOR EACH ROW EXECUTE FUNCTION trigger_set_timestamp();

CREATE TRIGGER set_timestamp_tasks
BEFORE UPDATE ON tasks_state_machine
FOR EACH ROW EXECUTE FUNCTION trigger_set_timestamp();
