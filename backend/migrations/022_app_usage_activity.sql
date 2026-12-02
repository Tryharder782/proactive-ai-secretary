-- Append-only P-63 migration: opt-in hourly app usage statistics (time and duration only).
-- 0 prompt tokens at rest; user can disable consent and wipe all rows via DELETE /api/v1/analytics/app-usage.

CREATE TABLE IF NOT EXISTS app_usage_hourly (
    user_id UUID NOT NULL REFERENCES user_persona_state(user_id) ON DELETE CASCADE,
    bucket_start_utc TIMESTAMPTZ NOT NULL,
    package_name VARCHAR(160) NOT NULL,
    app_label VARCHAR(160) NOT NULL,
    category VARCHAR(32) NOT NULL DEFAULT 'other',
    foreground_ms INTEGER NOT NULL CHECK (foreground_ms >= 0 AND foreground_ms <= 3600000),
    launch_count INTEGER NOT NULL DEFAULT 0 CHECK (launch_count >= 0 AND launch_count <= 5000),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (user_id, bucket_start_utc, package_name)
);

CREATE INDEX IF NOT EXISTS idx_app_usage_hourly_user_bucket
    ON app_usage_hourly (user_id, bucket_start_utc DESC);

CREATE INDEX IF NOT EXISTS idx_app_usage_hourly_user_pkg_bucket
    ON app_usage_hourly (user_id, package_name, bucket_start_utc DESC);
