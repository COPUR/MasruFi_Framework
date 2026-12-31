-- PostgreSQL bootstrap for RULE-DB-14 role separation and RULE-SEC-10 pgAudit
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'masrufi_ddl_owner') THEN
        CREATE ROLE masrufi_ddl_owner NOLOGIN;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'masrufi_app_dml') THEN
        CREATE ROLE masrufi_app_dml LOGIN NOSUPERUSER NOBYPASSRLS;
    ELSE
        ALTER ROLE masrufi_app_dml WITH NOSUPERUSER NOBYPASSRLS;
    END IF;
END
$$;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_available_extensions WHERE name = 'pgaudit') THEN
        CREATE EXTENSION IF NOT EXISTS pgaudit;
    ELSE
        RAISE NOTICE 'pgaudit extension unavailable in minimal local image; JPA ComplianceAuditEntityListener active';
    END IF;
END
$$;
