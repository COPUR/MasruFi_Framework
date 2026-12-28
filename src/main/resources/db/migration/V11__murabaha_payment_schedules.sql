-- V11: Payment schedule entity table with optimistic locking @Version (MSF-39)
CREATE TABLE IF NOT EXISTS msf_murabaha_payment_schedules (
    schedule_id VARCHAR(64) PRIMARY KEY,
    case_id VARCHAR(64) NOT NULL UNIQUE REFERENCES msf_murabaha_cases (case_id),
    total_sale_minor BIGINT NOT NULL CHECK (total_sale_minor > 0),
    markup_minor BIGINT NOT NULL CHECK (markup_minor >= 0),
    outstanding_balance_minor BIGINT NOT NULL CHECK (outstanding_balance_minor >= 0),
    installments_json TEXT NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    version BIGINT NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_msf_payment_schedules_case ON msf_murabaha_payment_schedules (case_id);
