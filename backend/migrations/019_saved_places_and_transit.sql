-- P-60: Owner-scoped saved places, transit timetable cache, and task location persistence (0 prompt tokens at rest).

CREATE TABLE IF NOT EXISTS saved_places (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES user_persona_state(user_id) ON DELETE CASCADE,
    alias VARCHAR(64) NOT NULL,
    label VARCHAR(160) NOT NULL,
    query_ja VARCHAR(200),
    latitude DOUBLE PRECISION NOT NULL CHECK (latitude BETWEEN -90 AND 90),
    longitude DOUBLE PRECISION NOT NULL CHECK (longitude BETWEEN -180 AND 180),
    nearest_station VARCHAR(32),
    walk_to_station_min SMALLINT CHECK (walk_to_station_min IS NULL OR walk_to_station_min BETWEEN 0 AND 120),
    is_default_origin BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (user_id, alias)
);

CREATE INDEX IF NOT EXISTS idx_saved_places_user
    ON saved_places (user_id, is_default_origin DESC, alias ASC);

CREATE UNIQUE INDEX IF NOT EXISTS idx_saved_places_default_origin
    ON saved_places (user_id)
    WHERE is_default_origin = TRUE;

DROP TRIGGER IF EXISTS set_timestamp_saved_places ON saved_places;
CREATE TRIGGER set_timestamp_saved_places
    BEFORE UPDATE ON saved_places
    FOR EACH ROW EXECUTE FUNCTION trigger_set_timestamp();

CREATE TABLE IF NOT EXISTS transit_timetable_cache (
    corridor_key VARCHAR(64) NOT NULL,
    calendar_type VARCHAR(16) NOT NULL CHECK (calendar_type IN ('weekday', 'weekend')),
    departures_json JSONB NOT NULL,
    ride_minutes SMALLINT NOT NULL DEFAULT 4 CHECK (ride_minutes BETWEEN 1 AND 360),
    source VARCHAR(80) NOT NULL,
    fetched_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (corridor_key, calendar_type)
);

ALTER TABLE tasks_state_machine
    ADD COLUMN IF NOT EXISTS location VARCHAR(120);
