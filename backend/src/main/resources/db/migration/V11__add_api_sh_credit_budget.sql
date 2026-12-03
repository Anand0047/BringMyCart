CREATE TABLE api_sh_credit_usage (
    accounting_period DATE PRIMARY KEY,
    reserved_credits INTEGER NOT NULL DEFAULT 0,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_api_sh_credit_usage_nonnegative CHECK (reserved_credits >= 0)
);
