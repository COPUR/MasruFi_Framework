-- V12: Payment receipt entity table with itemized principal/profit allocation and @Version optimistic locking (MSF-40)
CREATE TABLE IF NOT EXISTS msf_murabaha_payment_receipts (
    receipt_id VARCHAR(64) PRIMARY KEY,
    case_id VARCHAR(64) NOT NULL REFERENCES msf_murabaha_cases (case_id),
    payment_id VARCHAR(64) NOT NULL,
    installment_number INTEGER NOT NULL CHECK (installment_number >= 1),
    total_paid_minor BIGINT NOT NULL CHECK (total_paid_minor > 0),
    principal_allocated_minor BIGINT NOT NULL CHECK (principal_allocated_minor >= 0),
    profit_allocated_minor BIGINT NOT NULL CHECK (profit_allocated_minor >= 0),
    charity_donation_minor BIGINT NOT NULL DEFAULT 0 CHECK (charity_donation_minor >= 0),
    interest_accrued_minor BIGINT NOT NULL DEFAULT 0 CHECK (interest_accrued_minor = 0),
    currency VARCHAR(3) NOT NULL,
    issued_at TIMESTAMP WITH TIME ZONE NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_msf_receipts_case_installment UNIQUE (case_id, installment_number),
    CONSTRAINT chk_msf_receipt_allocation_sum CHECK (principal_allocated_minor + profit_allocated_minor = total_paid_minor)
);

CREATE INDEX IF NOT EXISTS idx_msf_payment_receipts_case ON msf_murabaha_payment_receipts (case_id, installment_number);
