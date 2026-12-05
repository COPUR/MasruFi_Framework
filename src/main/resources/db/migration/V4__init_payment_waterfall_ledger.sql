CREATE TABLE IF NOT EXISTS msf_payment_waterfall_ledger (
    allocation_id VARCHAR(64) PRIMARY KEY,
    loan_id VARCHAR(64) NOT NULL,
    payer_id VARCHAR(64) NOT NULL,
    account_mode VARCHAR(32) NOT NULL,
    payment_amount NUMERIC(19, 2) NOT NULL,
    currency VARCHAR(3) NOT NULL,
    assessed_late_fee NUMERIC(19, 2) NOT NULL,
    penalty_charge NUMERIC(19, 2) NOT NULL,
    fees_applied NUMERIC(19, 2) NOT NULL,
    interest_applied NUMERIC(19, 2) NOT NULL,
    principal_applied NUMERIC(19, 2) NOT NULL,
    unapplied_excess NUMERIC(19, 2) NOT NULL,
    remaining_fees_due NUMERIC(19, 2) NOT NULL,
    remaining_interest_due NUMERIC(19, 2) NOT NULL,
    remaining_principal_due NUMERIC(19, 2) NOT NULL,
    total_remaining_balance NUMERIC(19, 2) NOT NULL,
    partial_payment BOOLEAN NOT NULL,
    partial_payment_disposition VARCHAR(48) NOT NULL,
    charity_routed BOOLEAN NOT NULL,
    tila_compliant BOOLEAN NOT NULL,
    respa_compliant BOOLEAN NOT NULL,
    fdcpa_compliant BOOLEAN NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    fapi_interaction_id VARCHAR(128) NOT NULL,
    processed_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_msf_waterfall_loan_time ON msf_payment_waterfall_ledger (loan_id, processed_at);
CREATE UNIQUE INDEX IF NOT EXISTS uk_msf_waterfall_loan_idem ON msf_payment_waterfall_ledger (loan_id, idempotency_key);
