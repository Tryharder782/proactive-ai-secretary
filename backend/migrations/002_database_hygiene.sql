-- B-09: append-only corrections; 001 is an immutable legacy baseline.
ALTER TABLE user_persona_state ALTER COLUMN persona_payload SET DEFAULT '{
  "identity_summary": {
    "archetype": "Pragmatic builder / chronic night-procrastinator",
    "communication_style": "Direct, sarcastic, zero fluff, dark humor allowed, hates corporate politeness",
    "language": "ru",
    "study_style": "High-tempo blitz questions, Pareto 20/80, error-driven drills, no long theoretical lectures"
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

-- Preserve an existing lowercase study_style if both keys are present.
UPDATE user_persona_state
SET persona_payload = jsonb_set(
    persona_payload, '{identity_summary}',
    ((persona_payload->'identity_summary') - 'Study_style') ||
    CASE WHEN persona_payload->'identity_summary' ? 'study_style' THEN '{}'::jsonb
         ELSE jsonb_build_object('study_style', persona_payload#>'{identity_summary,Study_style}') END
)
WHERE persona_payload->'identity_summary' ? 'Study_style';

UPDATE user_persona_state
SET persona_payload = jsonb_set(
    persona_payload, '{priority_matrix,study_routine}',
    to_jsonb(replace(persona_payload#>>'{priority_matrix,study_routine}', 'reviewsfor', 'reviews for'))
)
WHERE persona_payload#>>'{priority_matrix,study_routine}' LIKE '%reviewsfor%';

CREATE INDEX IF NOT EXISTS idx_tasks_active_window ON tasks_state_machine (user_id, status, scheduled_at)
WHERE status IN ('pending', 'in_progress', 'snoozed', 'delegated');

CREATE INDEX IF NOT EXISTS idx_study_materials_subject ON study_materials_registry (user_id, subject_tag);

CREATE INDEX IF NOT EXISTS idx_episodic_logs_embedding ON episodic_logs
USING hnsw (embedding vector_cosine_ops)
WITH (m = 16, ef_construction = 64);

CREATE INDEX IF NOT EXISTS idx_episodic_unconsolidated ON episodic_logs (user_id, created_at)
WHERE consolidated_by_archivist = FALSE;

CREATE OR REPLACE TRIGGER set_timestamp_persona
BEFORE UPDATE ON user_persona_state
FOR EACH ROW EXECUTE FUNCTION trigger_set_timestamp();

CREATE OR REPLACE TRIGGER set_timestamp_tasks
BEFORE UPDATE ON tasks_state_machine
FOR EACH ROW EXECUTE FUNCTION trigger_set_timestamp();

