-- P-50: Separate check_in_at from scheduled_at and anchor recurring instances to recurring_schedules.
-- Idempotent and safe against pre-existing identical rows created by earlier race/overwrite bugs.

ALTER TABLE tasks_state_machine
    ADD COLUMN IF NOT EXISTS check_in_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS recurring_anchor_id UUID REFERENCES recurring_schedules(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS occurrence_date DATE;

-- Backfill check_in_at on any already-running tasks so start/expiry behavior remains consistent.
UPDATE tasks_state_machine
SET check_in_at = scheduled_at
WHERE timer_seconds IS NULL
  AND status = 'in_progress'::task_status
  AND check_in_at IS NULL;

-- Safely link canonical recurring rows (at most one per (user_id, recurring_anchor_id, occurrence_date)).
WITH ranked_anchor_matches AS (
    SELECT
        t.id AS task_id,
        rs.id AS anchor_id,
        (
            t.scheduled_at AT TIME ZONE COALESCE(
                NULLIF(BTRIM(p.persona_payload#>>'{identity_summary,timezone}'), ''),
                'Asia/Tokyo'
            )
        )::date AS occ_date,
        ROW_NUMBER() OVER (
            PARTITION BY
                t.user_id,
                rs.id,
                (
                    t.scheduled_at AT TIME ZONE COALESCE(
                        NULLIF(BTRIM(p.persona_payload#>>'{identity_summary,timezone}'), ''),
                        'Asia/Tokyo'
                    )
                )::date
            ORDER BY t.created_at ASC, t.id ASC
        ) AS rn
    FROM tasks_state_machine t
    JOIN recurring_schedules rs
      ON rs.user_id = t.user_id
     AND rs.title = t.title
     AND rs.recurrence_rule = t.recurrence_rule
    LEFT JOIN user_persona_state p
      ON p.user_id = t.user_id
    WHERE t.timer_seconds IS NULL
      AND t.recurring_anchor_id IS NULL
      AND (
          t.scheduled_at AT TIME ZONE COALESCE(
              NULLIF(BTRIM(p.persona_payload#>>'{identity_summary,timezone}'), ''),
              'Asia/Tokyo'
          )
      )::time = rs.local_start_time
      AND NOT EXISTS (
          SELECT 1
          FROM tasks_state_machine existing
          WHERE existing.user_id = t.user_id
            AND existing.recurring_anchor_id = rs.id
            AND existing.occurrence_date = (
                t.scheduled_at AT TIME ZONE COALESCE(
                    NULLIF(BTRIM(p.persona_payload#>>'{identity_summary,timezone}'), ''),
                    'Asia/Tokyo'
                )
            )::date
      )
)
UPDATE tasks_state_machine t
SET recurring_anchor_id = r.anchor_id,
    occurrence_date = r.occ_date
FROM ranked_anchor_matches r
WHERE t.id = r.task_id
  AND r.rn = 1;

CREATE UNIQUE INDEX IF NOT EXISTS uq_tasks_recurring_anchor_day
    ON tasks_state_machine (user_id, recurring_anchor_id, occurrence_date)
    WHERE recurring_anchor_id IS NOT NULL AND occurrence_date IS NOT NULL;
