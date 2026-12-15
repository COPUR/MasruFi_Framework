CREATE TABLE msf_murabaha_markup_amendments (
    amendment_id VARCHAR(64) PRIMARY KEY,
    case_id VARCHAR(64) NOT NULL REFERENCES msf_murabaha_cases (case_id),
    mandate_id VARCHAR(64) NOT NULL REFERENCES msf_agent_mandates (mandate_id),
    actor_id VARCHAR(64) NOT NULL,
    previous_markup_minor BIGINT NOT NULL CHECK (previous_markup_minor >= 0),
    new_markup_minor BIGINT NOT NULL CHECK (new_markup_minor >= 0),
    previous_total_sale_minor BIGINT NOT NULL CHECK (previous_total_sale_minor > 0),
    new_total_sale_minor BIGINT NOT NULL CHECK (new_total_sale_minor > 0),
    currency VARCHAR(3) NOT NULL,
    case_status_at_amendment VARCHAR(48) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    amended_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_msf_markup_amendments_case ON msf_murabaha_markup_amendments (case_id, amended_at);
