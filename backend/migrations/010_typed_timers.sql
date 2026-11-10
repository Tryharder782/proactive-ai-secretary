-- P-10a: Explicit countdown identity; no title-based backfill of existing tasks.
ALTER TABLE tasks_state_machine ADD COLUMN IF NOT EXISTS timer_seconds INTEGER;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conrelid = 'tasks_state_machine'::regclass AND conname = 'tasks_timer_identity_check'
    ) THEN
        ALTER TABLE tasks_state_machine ADD CONSTRAINT tasks_timer_identity_check CHECK (
            timer_seconds IS NULL OR (
                timer_seconds BETWEEN 1 AND 14400 AND category = 'life'
                AND escalation_level = 'soft_push' AND NOT delegatable_to_ai
            )
        );
    END IF;
END;
$$;

CREATE OR REPLACE FUNCTION get_active_tasks_slice(
    p_user_id UUID,
    p_now TIMESTAMPTZ,
    p_tz TEXT
)
RETURNS JSONB AS $$
DECLARE
    v_tz TEXT;
    v_result JSONB;
BEGIN
    v_tz := NULLIF(BTRIM(p_tz), '');
    IF v_tz IS NULL THEN
        SELECT COALESCE(NULLIF(BTRIM(p.persona_payload#>>'{identity_summary,timezone}'), ''), 'Asia/Tokyo')
        INTO v_tz FROM user_persona_state p WHERE p.user_id = p_user_id;
        v_tz := COALESCE(v_tz, 'Asia/Tokyo');
    END IF;

    SELECT COALESCE(jsonb_agg(
        jsonb_build_object(
            'id', t.id, 'title', t.title, 'cat', t.category, 'st', t.status,
            'at', CASE WHEN t.timer_seconds IS NULL THEN format_local_iso_minute(t.scheduled_at, v_tz)
                ELSE to_char(t.scheduled_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"') END,
            'dur_m', t.duration_min, 'esc', t.escalation_level, 'snoozes', t.snooze_count,
            'last_excuse', CASE WHEN jsonb_array_length(t.excuse_history) > 0
                THEN t.excuse_history->(jsonb_array_length(t.excuse_history) - 1)->>'excuse' ELSE NULL END,
            'fallback', t.fallback_action, 'ai_ready', (t.ai_worker_artifact_url IS NOT NULL)
        ) || CASE WHEN t.timer_seconds IS NULL THEN '{}'::jsonb
            ELSE jsonb_build_object('timer_s', t.timer_seconds) END
        ORDER BY t.scheduled_at ASC
    ), '[]'::jsonb)
    INTO v_result FROM tasks_state_machine t
    WHERE t.user_id = p_user_id
      AND t.status IN ('pending', 'in_progress', 'snoozed', 'delegated')
      AND t.scheduled_at <= (p_now + INTERVAL '36 hours');
    RETURN v_result;
END;
$$ LANGUAGE plpgsql STABLE;
