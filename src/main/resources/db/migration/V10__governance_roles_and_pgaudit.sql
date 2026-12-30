-- V10: Governance role separation (RULE-DB-14) and pgAudit compliance metadata (RULE-SEC-10)
-- Single-institution applicability recorded in docs/adr/ADR-RULE-DB-14-TENANCY-APPLICABILITY.md.
-- PostgreSQL bootstrap script deploy/postgres/init-roles-and-pgaudit.sql provisions:
--   CREATE ROLE masrufi_ddl_owner NOLOGIN;
--   CREATE ROLE masrufi_app_dml LOGIN NOSUPERUSER NOBYPASSRLS;
--   CREATE EXTENSION IF NOT EXISTS pgaudit;

CREATE TABLE IF NOT EXISTS msf_governance_db_controls (
    control_id VARCHAR(64) PRIMARY KEY,
    rule_id VARCHAR(32) NOT NULL,
    control_summary VARCHAR(255) NOT NULL,
    enforced BOOLEAN NOT NULL DEFAULT TRUE,
    recorded_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

INSERT INTO msf_governance_db_controls (control_id, rule_id, control_summary, enforced)
VALUES
    ('db-role-split', 'RULE-DB-14', 'DDL owner role separated from DML runtime role with NOSUPERUSER and NOBYPASSRLS', TRUE),
    ('pgaudit-compliance', 'RULE-SEC-10', 'PostgreSQL pgAudit extension and JPA compliance audit entity listener enabled', TRUE);
