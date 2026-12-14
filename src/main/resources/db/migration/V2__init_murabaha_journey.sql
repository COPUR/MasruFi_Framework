CREATE TABLE msf_agent_mandates (
    mandate_id VARCHAR(64) PRIMARY KEY,
    agent_id VARCHAR(64) NOT NULL,
    customer_id VARCHAR(64) NOT NULL,
    scopes_json VARCHAR(2000) NOT NULL,
    max_financing_minor BIGINT NOT NULL,
    daily_aggregate_cap_minor BIGINT NOT NULL,
    consumed_daily_minor BIGINT NOT NULL,
    last_usage_date DATE,
    currency VARCHAR(3) NOT NULL,
    allowed_asset_categories_json VARCHAR(2000) NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    revoked BOOLEAN NOT NULL,
    version BIGINT NOT NULL DEFAULT 0
);

CREATE INDEX idx_msf_mandates_agent ON msf_agent_mandates (agent_id);

CREATE TABLE msf_murabaha_cases (
    case_id VARCHAR(64) PRIMARY KEY,
    mandate_id VARCHAR(64) NOT NULL REFERENCES msf_agent_mandates (mandate_id),
    customer_id VARCHAR(64) NOT NULL,
    asset_category VARCHAR(128) NOT NULL,
    asset_description VARCHAR(1000) NOT NULL,
    supplier_ref VARCHAR(64) NOT NULL,
    cost_price_minor BIGINT NOT NULL,
    markup_minor BIGINT NOT NULL,
    total_sale_minor BIGINT NOT NULL,
    currency VARCHAR(3) NOT NULL,
    installment_count INTEGER NOT NULL,
    sharia_rule_version VARCHAR(64) NOT NULL,
    status VARCHAR(48) NOT NULL,
    screening_notes_json VARCHAR(4000) NOT NULL,
    asset_acquisition_ref VARCHAR(128),
    human_signer_id VARCHAR(64),
    signature_reference VARCHAR(128),
    signed_at TIMESTAMP WITH TIME ZONE,
    human_signature_recorded BOOLEAN NOT NULL,
    installments_json VARCHAR(16000) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0
);

CREATE INDEX idx_msf_cases_mandate ON msf_murabaha_cases (mandate_id);

CREATE TABLE msf_idempotency_records (
    record_id VARCHAR(200) PRIMARY KEY,
    scope VARCHAR(64) NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    outcome_status INTEGER NOT NULL,
    payload_type VARCHAR(64) NOT NULL,
    payload_json VARCHAR(16000) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_msf_idempotency_scope_key UNIQUE (scope, idempotency_key)
);

CREATE INDEX idx_msf_idempotency_expires_at ON msf_idempotency_records (expires_at);

CREATE TABLE msf_outbox_events (
    ce_id VARCHAR(64) PRIMARY KEY,
    ce_type VARCHAR(128) NOT NULL,
    ce_spec_version VARCHAR(16) NOT NULL,
    ce_source VARCHAR(255) NOT NULL,
    ce_time TIMESTAMP WITH TIME ZONE NOT NULL,
    traceparent VARCHAR(128) NOT NULL,
    mandate_id VARCHAR(64) NOT NULL,
    topic VARCHAR(128) NOT NULL,
    partition_key VARCHAR(128) NOT NULL,
    payload_json VARCHAR(16000) NOT NULL,
    confirmed_at TIMESTAMP WITH TIME ZONE
);

CREATE INDEX idx_msf_outbox_partition_time ON msf_outbox_events (partition_key, ce_time);
CREATE INDEX idx_msf_outbox_mandate_time ON msf_outbox_events (mandate_id, ce_time);
