-- P-58: Separate agent-authored notes from user notes (`description`) on tasks (0 prompt tokens at rest).
ALTER TABLE tasks_state_machine
    ADD COLUMN IF NOT EXISTS agent_notes TEXT;
