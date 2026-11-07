-- P-02: Per-user IANA timezone in Layer 1 persona, local-time 36h task slice, and per-user 03:00 archivist due date.
ALTER TABLE user_persona_state ALTER COLUMN persona_payload SET DEFAULT '{
  "identity_summary": {
    "archetype": "Pragmatic builder / chronic night-procrastinator",
    "communication_style": "Direct, sarcastic, zero fluff, dark humor allowed, hates corporate politeness",
    "language": "ru",
    "study_style": "High-tempo blitz questions, Pareto 20/80, error-driven drills, no long theoretical lectures",
    "timezone": "Asia/Tokyo"
  },
  "priority_matrix": {
    "study_routine": "ALWAYS delegate to background AI worker (gemini-3.8-flash) to draft solutions; user only reviews for 5 mins.",
    "study_exam": "NEVER let user skip. Schedule 45-60 min live sprints with gemini-4-argon tutor. Enforce Pareto 20/80.",
    "project": "Protect deep work blocks before 21:00; block distractions.",
    "life": "Batch low-energy chores into afternoon slumps."
  },
  "energy_and_procrastination_patterns": {
    "peak_focus_windows": [
      "11:00-14:00",
      "18:30-21:30"
    ],
    "danger_zones": [
      "After 22:00 user drains out and doomscrolls; hard tasks scheduled after 22:30 have 85% snooze rate"
    ],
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
}'::jsonb;

UPDATE user_persona_state
SET persona_payload = jsonb_set(
    persona_payload,
    '{identity_summary,timezone}',
    '"Asia/Tokyo"'::jsonb,
    TRUE
)
WHERE COALESCE(BTRIM(persona_payload#>>'{identity_summary,timezone}'), '') = '';

CREATE OR REPLACE FUNCTION format_local_iso_minute(
    p_ts TIMESTAMPTZ,
    p_tz TEXT DEFAULT 'Asia/Tokyo'
)
RETURNS TEXT AS $$
DECLARE
    v_tz TEXT := COALESCE(NULLIF(BTRIM(p_tz), ''), 'Asia/Tokyo');
    v_utc TIMESTAMP := p_ts AT TIME ZONE 'UTC';
    v_local TIMESTAMP;
    v_offset_min INTEGER;
BEGIN
    IF UPPER(v_tz) = 'UTC' THEN
        RETURN to_char(v_utc, 'YYYY-MM-DD"T"HH24:MI"Z"');
    END IF;

    BEGIN
        v_local := p_ts AT TIME ZONE v_tz;
    EXCEPTION WHEN OTHERS THEN
        v_tz := 'Asia/Tokyo';
        v_local := p_ts AT TIME ZONE v_tz;
    END;

    v_offset_min := ROUND(EXTRACT(EPOCH FROM (v_local - v_utc)) / 60.0)::INTEGER;
    RETURN to_char(v_local, 'YYYY-MM-DD"T"HH24:MI')
        || CASE WHEN v_offset_min >= 0 THEN '+' ELSE '-' END
        || lpad((abs(v_offset_min) / 60)::TEXT, 2, '0')
        || ':'
        || lpad((abs(v_offset_min) % 60)::TEXT, 2, '0');
END;
$$ LANGUAGE plpgsql STABLE;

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
        INTO v_tz
        FROM user_persona_state p
        WHERE p.user_id = p_user_id;
        v_tz := COALESCE(v_tz, 'Asia/Tokyo');
    END IF;

    SELECT COALESCE(
        jsonb_agg(
            jsonb_build_object(
                'id', t.id,
                'title', t.title,
                'cat', t.category,
                'st', t.status,
                'at', format_local_iso_minute(t.scheduled_at, v_tz),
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
    INTO v_result
    FROM tasks_state_machine t
    WHERE t.user_id = p_user_id
      AND t.status IN ('pending', 'in_progress', 'snoozed', 'delegated')
      AND t.scheduled_at <= (p_now + INTERVAL '36 hours');

    RETURN v_result;
END;
$$ LANGUAGE plpgsql STABLE;

CREATE OR REPLACE FUNCTION user_archivist_due_date(
    p_now TIMESTAMPTZ,
    p_tz TEXT,
    p_fallback_tz TEXT DEFAULT 'Asia/Tokyo'
)
RETURNS DATE AS $$
DECLARE
    v_fallback TEXT := COALESCE(NULLIF(BTRIM(p_fallback_tz), ''), 'Asia/Tokyo');
    v_tz TEXT := COALESCE(NULLIF(BTRIM(p_tz), ''), v_fallback);
    v_local TIMESTAMP;
BEGIN
    BEGIN
        v_local := p_now AT TIME ZONE v_tz;
    EXCEPTION WHEN OTHERS THEN
        BEGIN
            v_local := p_now AT TIME ZONE v_fallback;
        EXCEPTION WHEN OTHERS THEN
            v_local := p_now AT TIME ZONE 'Asia/Tokyo';
        END;
    END;

    IF EXTRACT(HOUR FROM v_local) < 3 THEN
        RETURN NULL;
    END IF;
    RETURN v_local::DATE;
END;
$$ LANGUAGE plpgsql STABLE;
