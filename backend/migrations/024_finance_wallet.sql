-- P-70: Personal Wallet & Finance tracking (0 prompt tokens at rest; never injected into active prompt slices).

CREATE TABLE IF NOT EXISTS finance_settings (
    user_id UUID PRIMARY KEY REFERENCES user_persona_state(user_id) ON DELETE CASCADE,
    base_currency VARCHAR(8) NOT NULL DEFAULT 'JPY',
    monthly_spending_limit NUMERIC(14, 2) CHECK (monthly_spending_limit IS NULL OR monthly_spending_limit > 0),
    nightly_advice_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

DROP TRIGGER IF EXISTS set_timestamp_finance_settings ON finance_settings;
CREATE TRIGGER set_timestamp_finance_settings
    BEFORE UPDATE ON finance_settings
    FOR EACH ROW EXECUTE FUNCTION trigger_set_timestamp();

CREATE TABLE IF NOT EXISTS finance_transactions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES user_persona_state(user_id) ON DELETE CASCADE,
    kind VARCHAR(16) NOT NULL CHECK (kind IN ('debit', 'credit')),
    category VARCHAR(32) NOT NULL CHECK (
        category IN (
            'food', 'transport', 'housing', 'study_work', 'health_sport',
            'fun_social', 'shopping', 'travel', 'other',
            'work_freelance', 'salary_stipend', 'transfer_gift', 'refund_other'
        )
    ),
    title VARCHAR(160) NOT NULL,
    amount NUMERIC(14, 2) NOT NULL CHECK (amount > 0),
    currency VARCHAR(8) NOT NULL DEFAULT 'JPY',
    base_amount NUMERIC(14, 2) NOT NULL CHECK (base_amount > 0),
    base_currency VARCHAR(8) NOT NULL DEFAULT 'JPY',
    fx_rate NUMERIC(18, 8) NOT NULL DEFAULT 1.0 CHECK (fx_rate > 0),
    fx_source VARCHAR(64) NOT NULL DEFAULT 'identity',
    note TEXT NOT NULL DEFAULT '',
    source VARCHAR(24) NOT NULL DEFAULT 'assistant' CHECK (source IN ('assistant', 'manual', 'receipt_photo')),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_finance_transactions_user_occurred
    ON finance_transactions (user_id, occurred_at DESC, id DESC);

DROP TRIGGER IF EXISTS set_timestamp_finance_transactions ON finance_transactions;
CREATE TRIGGER set_timestamp_finance_transactions
    BEFORE UPDATE ON finance_transactions
    FOR EACH ROW EXECUTE FUNCTION trigger_set_timestamp();

CREATE TABLE IF NOT EXISTS finance_fx_rates (
    base_currency VARCHAR(8) PRIMARY KEY,
    rates_json JSONB NOT NULL,
    provider VARCHAR(64) NOT NULL,
    fetched_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
