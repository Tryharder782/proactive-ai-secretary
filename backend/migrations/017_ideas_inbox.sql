-- P-57: Dedicated Ideas inbox (0 prompt tokens at rest; never injected into active prompt slices).

CREATE TABLE IF NOT EXISTS ideas_inbox (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES user_persona_state(user_id) ON DELETE CASCADE,
    title VARCHAR(200) NOT NULL,
    body TEXT NOT NULL DEFAULT '',
    tag VARCHAR(64),
    pinned BOOLEAN NOT NULL DEFAULT FALSE,
    archived BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_ideas_inbox_user_feed
    ON ideas_inbox (user_id, archived, pinned DESC, updated_at DESC, id DESC);

DROP TRIGGER IF EXISTS set_timestamp_ideas_inbox ON ideas_inbox;
CREATE TRIGGER set_timestamp_ideas_inbox
    BEFORE UPDATE ON ideas_inbox
    FOR EACH ROW EXECUTE FUNCTION trigger_set_timestamp();
