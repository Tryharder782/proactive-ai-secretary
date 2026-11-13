-- P-34: Weekly anchors / recurring schedules template table + demo owner's university & gym anchors.
-- Preserves synthetic uuid4() users completely empty while idempotently seeding owner 0000...0001
-- whenever that owner row already exists or is later created.

CREATE TABLE IF NOT EXISTS recurring_schedules (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES user_persona_state(user_id) ON DELETE CASCADE,
    title VARCHAR(255) NOT NULL,
    category task_category NOT NULL,
    local_start_time TIME NOT NULL,
    duration_min INT NOT NULL CHECK (duration_min BETWEEN 5 AND 240),
    recurrence_rule VARCHAR(64) NOT NULL,
    escalation_level escalation_level NOT NULL DEFAULT 'soft_push',
    criticality VARCHAR(24) NOT NULL DEFAULT 'ordinary',
    location VARCHAR(120),
    notes TEXT,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (user_id, title, local_start_time, recurrence_rule)
);

CREATE INDEX IF NOT EXISTS idx_recurring_schedules_user_active
    ON recurring_schedules (user_id, is_active);

CREATE OR REPLACE FUNCTION seed_owner_weekly_anchors(target_user UUID) RETURNS VOID
LANGUAGE plpgsql AS $$
BEGIN
    IF target_user <> '00000000-0000-0000-0000-000000000001'::uuid THEN
        RETURN;
    END IF;
    INSERT INTO recurring_schedules (
        user_id,
        title,
        category,
        local_start_time,
        duration_min,
        recurrence_rule,
        escalation_level,
        criticality,
        location,
        notes
    )
    VALUES
        (
            target_user,
            'Intermediate Microeconomics',
            'study_exam',
            TIME '14:05',
            75,
            'mon,wed',
            'soft_push',
            'ordinary',
            'Room A-201',
            'Core Econ | Mon/Wed 14:05-15:20'
        ),
        (
            target_user,
            'Introduction to Global Business Management',
            'study_routine',
            TIME '15:30',
            75,
            'mon,wed',
            'soft_push',
            'ordinary',
            'Room B-104',
            'Management | Mon/Wed 15:30-16:45'
        ),
        (
            target_user,
            'Зал (после пар + дорога)',
            'life',
            TIME '16:55',
            75,
            'mon,wed',
            'soft_push',
            'ordinary',
            'Gym',
            '1h workout + 15m round-trip commute'
        ),
        (
            target_user,
            'Derivatives',
            'study_exam',
            TIME '10:25',
            75,
            'tue,thu',
            'soft_push',
            'ordinary',
            'Room A-201',
            'Finance | Tue/Thu 10:25-11:40 (moderate interest)'
        ),
        (
            target_user,
            'Advanced Strategic Management',
            'study_routine',
            TIME '12:40',
            75,
            'tue,thu',
            'soft_push',
            'ordinary',
            'Lecture Hall B',
            'Management | Tue/Thu 12:40-13:55 (minimum effort / delegation eligible)'
        ),
        (
            target_user,
            'Risk Management',
            'study_routine',
            TIME '14:05',
            75,
            'tue,thu',
            'soft_push',
            'ordinary',
            'Room C-202',
            'Risk Mgmt | Tue/Thu 14:05-15:20 (minimum effort / delegation eligible)'
        ),
        (
            target_user,
            'Labor Economics: Jobs, Wages, and Why They Matter',
            'study_exam',
            TIME '15:30',
            75,
            'tue,thu',
            'soft_push',
            'ordinary',
            'Room A-202',
            'Core Econ | Tue/Thu 15:30-16:45 (moderate interest)'
        ),
        (
            target_user,
            'The Anthropology of Japan',
            'study_routine',
            TIME '16:55',
            75,
            'tue,thu',
            'soft_push',
            'ordinary',
            'Room B-104',
            'Area Studies | Tue/Thu 16:55-18:10 (minimum effort / delegation eligible)'
        ),
        (
            target_user,
            'Зал (пятница + дорога)',
            'life',
            TIME '17:00',
            75,
            'fri',
            'soft_push',
            'ordinary',
            'Gym',
            '1h workout + 15m round-trip commute'
        )
    ON CONFLICT (user_id, title, local_start_time, recurrence_rule) DO NOTHING;
END;
$$;

CREATE OR REPLACE FUNCTION trg_seed_owner_weekly_anchors() RETURNS TRIGGER
LANGUAGE plpgsql AS $$
BEGIN
    PERFORM seed_owner_weekly_anchors(NEW.user_id);
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_user_persona_seed_anchors ON user_persona_state;
CREATE TRIGGER trg_user_persona_seed_anchors
    AFTER INSERT ON user_persona_state
    FOR EACH ROW
    WHEN (NEW.user_id = '00000000-0000-0000-0000-000000000001'::uuid)
    EXECUTE FUNCTION trg_seed_owner_weekly_anchors();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM user_persona_state WHERE user_id = '00000000-0000-0000-0000-000000000001'::uuid) THEN
        PERFORM seed_owner_weekly_anchors('00000000-0000-0000-0000-000000000001'::uuid);
    END IF;
END;
$$;
