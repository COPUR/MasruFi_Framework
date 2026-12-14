CREATE TABLE msf_murabaha_payments (
    payment_id VARCHAR(64) PRIMARY KEY,
    case_id VARCHAR(64) NOT NULL REFERENCES msf_murabaha_cases (case_id),
    installment_number INTEGER NOT NULL CHECK (installment_number >= 1),
    amount_due_minor BIGINT NOT NULL CHECK (amount_due_minor > 0),
    amount_paid_minor BIGINT NOT NULL CHECK (amount_paid_minor > 0),
    days_late INTEGER NOT NULL DEFAULT 0 CHECK (days_late >= 0),
    late_charge_minor BIGINT NOT NULL DEFAULT 0 CHECK (late_charge_minor >= 0),
    charity_donation_minor BIGINT NOT NULL DEFAULT 0 CHECK (charity_donation_minor = late_charge_minor),
    servicer_income_minor BIGINT NOT NULL DEFAULT 0 CHECK (servicer_income_minor = 0),
    interest_accrued_minor BIGINT NOT NULL DEFAULT 0 CHECK (interest_accrued_minor = 0),
    currency VARCHAR(3) NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    paid_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_msf_payments_case_installment UNIQUE (case_id, installment_number)
);

CREATE INDEX idx_msf_payments_case ON msf_murabaha_payments (case_id, installment_number);

CREATE TABLE msf_charity_donations (
    donation_id VARCHAR(64) PRIMARY KEY,
    payment_id VARCHAR(64) NOT NULL UNIQUE REFERENCES msf_murabaha_payments (payment_id),
    case_id VARCHAR(64) NOT NULL REFERENCES msf_murabaha_cases (case_id),
    customer_id VARCHAR(64) NOT NULL,
    amount_minor BIGINT NOT NULL CHECK (amount_minor > 0),
    currency VARCHAR(3) NOT NULL,
    charity_pool_code VARCHAR(64) NOT NULL,
    disposition_status VARCHAR(32) NOT NULL,
    recorded_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_msf_charity_case ON msf_charity_donations (case_id, recorded_at);

ALTER TABLE msf_murabaha_cases ADD COLUMN settled_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE msf_murabaha_cases ADD COLUMN settlement_amount_minor BIGINT;
ALTER TABLE msf_murabaha_cases ADD COLUMN settlement_penalty_minor BIGINT NOT NULL DEFAULT 0 CHECK (settlement_penalty_minor = 0);
ALTER TABLE msf_murabaha_cases ADD COLUMN early_settlement BOOLEAN NOT NULL DEFAULT FALSE;
