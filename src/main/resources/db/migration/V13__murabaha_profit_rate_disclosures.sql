-- V13: Immutable Murabaha profit-rate disclosures with @Version optimistic locking (MSF-44)
CREATE TABLE IF NOT EXISTS msf_murabaha_profit_rate_disclosures (
    disclosure_id VARCHAR(64) PRIMARY KEY,
    case_id VARCHAR(64) NOT NULL UNIQUE REFERENCES msf_murabaha_cases (case_id),
    cost_price_minor BIGINT NOT NULL CHECK (cost_price_minor > 0),
    markup_minor BIGINT NOT NULL CHECK (markup_minor >= 0),
    total_sale_minor BIGINT NOT NULL CHECK (total_sale_minor > 0),
    profit_rate_bps BIGINT NOT NULL CHECK (profit_rate_bps >= 0),
    currency VARCHAR(3) NOT NULL,
    sharia_rule_version VARCHAR(64) NOT NULL,
    asset_ownership_verified BOOLEAN NOT NULL,
    disclosure_digest VARCHAR(64) NOT NULL,
    disclosed_at TIMESTAMP WITH TIME ZONE NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT chk_msf_disclosure_price_sum CHECK (cost_price_minor + markup_minor = total_sale_minor)
);

CREATE INDEX IF NOT EXISTS idx_msf_profit_rate_disclosures_case ON msf_murabaha_profit_rate_disclosures (case_id);
