-- V11: MSF-41 Sharia-compliant financial product orchestration Control Records
CREATE TABLE IF NOT EXISTS msf_product_orchestrations (
    orchestration_id VARCHAR(64) PRIMARY KEY,
    contract_type VARCHAR(32) NOT NULL,
    sharia_standard VARCHAR(64) NOT NULL,
    customer_id VARCHAR(64) NOT NULL,
    mandate_id VARCHAR(64) NOT NULL,
    asset_category VARCHAR(64) NOT NULL,
    asset_description VARCHAR(1000) NOT NULL,
    principal_minor BIGINT NOT NULL CHECK (principal_minor > 0),
    profit_or_rental_minor BIGINT NOT NULL CHECK (profit_or_rental_minor >= 0),
    total_obligation_minor BIGINT NOT NULL CHECK (total_obligation_minor > 0),
    currency VARCHAR(3) NOT NULL,
    sharia_rule_version VARCHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL,
    compliance_notes_json VARCHAR(4000) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    booked_at TIMESTAMP WITH TIME ZONE,
    settled_at TIMESTAMP WITH TIME ZONE,
    reversed_at TIMESTAMP WITH TIME ZONE,
    reversal_reason VARCHAR(512),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_msf_prod_orch_customer_created
    ON msf_product_orchestrations (customer_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_msf_prod_orch_type_status
    ON msf_product_orchestrations (contract_type, status);
