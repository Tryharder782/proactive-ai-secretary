-- P-55: Anchor user-created routines in recurring_schedules with optional anchor_date for interval rules.
-- Idempotent and safe across empty databases and existing live production rows.

ALTER TABLE recurring_schedules
    ADD COLUMN IF NOT EXISTS anchor_date DATE;

WITH active_recurring AS (
    SELECT DISTINCT ON (
        t.user_id,
        t.title,
        date_trunc(
            'minute',
            t.scheduled_at AT TIME ZONE COALESCE(
                NULLIF(BTRIM(p.persona_payload#>>'{identity_summary,timezone}'), ''),
                'Asia/Tokyo'
            )
        )::time,
        t.recurrence_rule
    )
        t.user_id,
        t.title,
        t.category,
        date_trunc(
            'minute',
            t.scheduled_at AT TIME ZONE COALESCE(
                NULLIF(BTRIM(p.persona_payload#>>'{identity_summary,timezone}'), ''),
                'Asia/Tokyo'
            )
        )::time AS local_start_time,
        LEAST(240, GREATEST(5, t.duration_min)) AS duration_min,
        t.recurrence_rule,
        t.escalation_level,
        (
            t.scheduled_at AT TIME ZONE COALESCE(
                NULLIF(BTRIM(p.persona_payload#>>'{identity_summary,timezone}'), ''),
                'Asia/Tokyo'
            )
        )::date AS anchor_date
    FROM tasks_state_machine t
    LEFT JOIN user_persona_state p
      ON p.user_id = t.user_id
    WHERE t.timer_seconds IS NULL
      AND t.recurring_anchor_id IS NULL
      AND t.recurrence_rule IS NOT NULL
      AND BTRIM(t.recurrence_rule) <> ''
      AND t.status IN ('pending', 'in_progress', 'snoozed', 'delegated')
    ORDER BY
        t.user_id,
        t.title,
        date_trunc(
            'minute',
            t.scheduled_at AT TIME ZONE COALESCE(
                NULLIF(BTRIM(p.persona_payload#>>'{identity_summary,timezone}'), ''),
                'Asia/Tokyo'
            )
        )::time,
        t.recurrence_rule,
        t.scheduled_at ASC
)
INSERT INTO recurring_schedules (
    user_id,
    title,
    category,
    local_start_time,
    duration_min,
    recurrence_rule,
    escalation_level,
    criticality,
    anchor_date,
    is_active
)
SELECT
    user_id,
    title,
    category,
    local_start_time,
    duration_min,
    recurrence_rule,
    escalation_level,
    'ordinary',
    anchor_date,
    TRUE
FROM active_recurring
ON CONFLICT (user_id, title, local_start_time, recurrence_rule)
DO UPDATE SET
    is_active = TRUE,
    anchor_date = COALESCE(recurring_schedules.anchor_date, EXCLUDED.anchor_date),
    updated_at = NOW();

WITH ranked_anchor_links AS (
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
      AND date_trunc(
          'minute',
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
FROM ranked_anchor_links r
WHERE t.id = r.task_id
  AND r.rn = 1;
