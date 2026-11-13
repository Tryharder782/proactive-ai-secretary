-- P-31: Update default UserPersonaState schema and personalize the owner's baseline profile.
-- Preserves current_resistance_level=3 on table DEFAULT for existing synthetic/new-user expectations,
-- while seeding demo owner's actual Kofu/university/Project/gym profile on the owner row if not yet personalized.

ALTER TABLE user_persona_state ALTER COLUMN persona_payload SET DEFAULT '{
  "identity_summary": {
    "preferred_name": "Алекс",
    "location": "Токио, Япония",
    "archetype": "Senior university student (EN) & freelance web developer",
    "communication_style": "Дружеский, поддерживающий, ценит старания; чётко без токсичности",
    "language": "ru",
    "study_language": "en",
    "study_style": "English study work + brief 2-min Russian summary; Pareto 20/80 minimum",
    "timezone": "Asia/Tokyo",
    "core_values": "Обещания людям #1; веб-разработка и зал"
  },
  "priority_matrix": {
    "study_routine": "Auto-draft in EN (+2m RU summary) via delegate_homework_worker; proactively offer on Anthropology/Strategic/Risk Mgmt",
    "study_exam": "Keep diploma safe; 45m sprint only when needed; moderate interest: Derivatives, Labor Econ",
    "project": "Client web dev & promises: priority morning/evening slots + Fri-Sun",
    "life": "Gym Mon/Wed post-16:45 & Fri (~75m); meal 30m, shower 10m; guard rest hours"
  },
  "daily_routine": {
    "sleep_window": "00:00-08:00",
    "quiet_hours": ["00:00-08:00", "rest blocks"],
    "typical_durations_min": {"gym_total": 75, "meal": 30, "shower": 10},
    "weekly_anchors": [
      "Mon/Wed: University 14:05-16:45 + gym",
      "Tue/Thu: University 10:25-18:10",
      "Fri-Sun: no classes, Fri gym + client dev"
    ]
  },
  "energy_and_procrastination_patterns": {
    "failure_mode": "Забывает планы в потоке других дел или вспоминает поздно; без отмазок",
    "peak_focus_windows": ["08:30-13:45 (Mon/Wed/Fri-Sun)", "19:15-23:30"],
    "danger_zones": ["Past 00:00 breaks sleep; Tue/Thu 10:25-18:10 heavy class day"],
    "excuse_triggers": [
      {
        "pattern": "забыл / занят другим / вспомнил поздно",
        "action": "Поддержать, перенести в ближайшее окно, мягкий Nudge + повтор 10-15м"
      },
      {
        "pattern": "обещание людям / дедлайн проекта / риск вылета",
        "action": "Критично: fullscreen_lock с чётким шагом"
      }
    ]
  },
  "nudge_preferences": {
    "ordinary_tasks": "soft_nudge",
    "critical_commitments": "fullscreen_lock",
    "proactive_delegation_offers": true
  },
  "current_resistance_level": 3
}'::jsonb;

UPDATE user_persona_state
SET persona_payload = jsonb_set(
    jsonb_set(
        (
            SELECT DEFAULT_EXPR
            FROM (
                SELECT '{
                  "identity_summary": {
                    "preferred_name": "Алекс",
                    "location": "Токио, Япония",
                    "archetype": "Senior university student (EN) & freelance web developer",
                    "communication_style": "Дружеский, поддерживающий, ценит старания; чётко без токсичности",
                    "language": "ru",
                    "study_language": "en",
                    "study_style": "English study work + brief 2-min Russian summary; Pareto 20/80 minimum",
                    "timezone": "Asia/Tokyo",
                    "core_values": "Обещания людям #1; веб-разработка и зал"
                  },
                  "priority_matrix": {
                    "study_routine": "Auto-draft in EN (+2m RU summary) via delegate_homework_worker; proactively offer on Anthropology/Strategic/Risk Mgmt",
                    "study_exam": "Keep diploma safe; 45m sprint only when needed; moderate interest: Derivatives, Labor Econ",
                    "project": "Client web dev & promises: priority morning/evening slots + Fri-Sun",
                    "life": "Gym Mon/Wed post-16:45 & Fri (~75m); meal 30m, shower 10m; guard rest hours"
                  },
                  "daily_routine": {
                    "sleep_window": "00:00-08:00",
                    "quiet_hours": ["00:00-08:00", "rest blocks"],
                    "typical_durations_min": {"gym_total": 75, "meal": 30, "shower": 10},
                    "weekly_anchors": [
                      "Mon/Wed: University 14:05-16:45 + gym",
                      "Tue/Thu: University 10:25-18:10",
                      "Fri-Sun: no classes, Fri gym + client dev"
                    ]
                  },
                  "energy_and_procrastination_patterns": {
                    "failure_mode": "Забывает планы в потоке других дел или вспоминает поздно; без отмазок",
                    "peak_focus_windows": ["08:30-13:45 (Mon/Wed/Fri-Sun)", "19:15-23:30"],
                    "danger_zones": ["Past 00:00 breaks sleep; Tue/Thu 10:25-18:10 heavy class day"],
                    "excuse_triggers": [
                      {
                        "pattern": "забыл / занят другим / вспомнил поздно",
                        "action": "Поддержать, перенести в ближайшее окно, мягкий Nudge + повтор 10-15м"
                      },
                      {
                        "pattern": "обещание людям / дедлайн проекта / риск вылета",
                        "action": "Критично: fullscreen_lock с чётким шагом"
                      }
                    ]
                  },
                  "nudge_preferences": {
                    "ordinary_tasks": "soft_nudge",
                    "critical_commitments": "fullscreen_lock",
                    "proactive_delegation_offers": true
                  },
                  "current_resistance_level": 2
                }'::jsonb AS DEFAULT_EXPR
            ) AS s
        ),
        '{identity_summary,timezone}',
        to_jsonb(COALESCE(NULLIF(BTRIM(persona_payload#>>'{identity_summary,timezone}'), ''), 'Asia/Tokyo'))
    ),
    '{current_resistance_level}',
    '2'::jsonb
)
WHERE user_id = '00000000-0000-0000-0000-000000000001'::uuid
  AND (persona_payload->'identity_summary'->>'preferred_name') IS NULL;
