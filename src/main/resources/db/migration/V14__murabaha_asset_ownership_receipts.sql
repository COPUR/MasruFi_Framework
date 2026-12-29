-- V14: Pre-sale institution asset ownership verification receipts with @Version optimistic locking (MSF-43)
CREATE TABLE IF NOT EXISTS msf_murabaha_asset_ownership_receipts (
    receipt_id VARCHAR(64) PRIMARY KEY,
    case_id VARCHAR(64) NOT NULL UNIQUE REFERENCES msf_murabaha_cases (case_id),
    supplier_ref VARCHAR(128) NOT NULL,
    acquisition_ref VARCHAR(128) NOT NULL,
    ownership_evidence_ref VARCHAR(128) NOT NULL,
    verified BOOLEAN NOT NULL DEFAULT TRUE,
    sharia_rule_version VARCHAR(64) NOT NULL,
    receipt_digest VARCHAR(64) NOT NULL,
    verified_at TIMESTAMP WITH TIME ZONE NOT NULL,
    version BIGINT NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_msf_asset_ownership_receipts_case ON msf_murabaha_asset_ownership_receipts (case_id);
