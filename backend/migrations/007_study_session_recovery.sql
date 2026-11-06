-- Persist active study subagent prompt/timer metadata so Android can recover in-progress sessions after state loss.
ALTER TABLE tasks_state_machine ADD COLUMN IF NOT EXISTS study_session_state JSONB;
