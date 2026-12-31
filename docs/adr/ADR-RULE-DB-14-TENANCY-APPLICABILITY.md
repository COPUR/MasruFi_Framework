# ADR: RULE-DB-14 & RULE-SEC-11 Tenancy Applicability and Role Separation

- **Status**: Accepted
- **Date**: 2026-12-27
- **Card**: MSF-38, MSF-41, MSF-60, MSF-61, MSF-62, MSF-63
- **Rules**: `RULE-DB-14` (source alias `RULE-MT-08`), `RULE-SEC-11`, `RULE-DB-07` addendum, `RULE-SEC-10`, `RULE-K8S-01`

## Context

`MasruFi_Framework` is deployed as a **single-institution** Islamic financing platform. All Flyway migrations (`V1..V9__*.sql`) and domain tables operate within a single institutional boundary with zero `tenant_id` columns.

The Golden Principles v4.0 additions introduce:
- `RULE-DB-14`: PostgreSQL Row-Level Security (`ENABLE ROW LEVEL SECURITY` and `FORCE ROW LEVEL SECURITY`), DDL migration owner vs `NOSUPERUSER` and `NOBYPASSRLS` DML runtime role split, fail-closed `NULLIF(current_setting('app.current_tenant', true), '')::uuid` policies, parameterized `SELECT set_config('app.current_tenant', $1, true)` inside open transactions, and composite `(tenant_id, id)` primary/foreign keys.
- `RULE-SEC-11`: Fail-closed tenant resolution rejecting malformed or unsolicited `X-Tenant-Id` headers with `403 Forbidden` and clearing request security/tenant context in `finally`.

## Decision

1. **Single-Institution Applicability (`RULE-DB-14`)**:
   - Because `MasruFi_Framework` is single-institution today, adding synthetic `tenant_id` columns to `V1..V9` tables is deferred until multi-tenant onboarding is approved.
   - **Mandatory controls applied now**:
     - DDL migration owner role (`masrufi_ddl_owner`) is separated from the DML runtime role (`masrufi_app_dml`), which is provisioned with `NOSUPERUSER` and `NOBYPASSRLS` (see `V10__governance_roles_and_pgaudit.sql` and `deploy/postgres/init-roles-and-pgaudit.sql`).
     - Any future multi-tenant table MUST enable `ENABLE ROW LEVEL SECURITY` and `FORCE ROW LEVEL SECURITY`, enforce `USING` and `WITH CHECK` via `NULLIF(current_setting('app.current_tenant', true), '')::uuid`, bind tenant context strictly via parameterized `SELECT set_config('app.current_tenant', $1, true)`, and use composite `(tenant_id, id)` primary and foreign keys.

2. **Fail-Closed Tenant Header Guard (`RULE-SEC-11`)**:
   - In single-institution mode, no caller may supply an unsolicited `X-Tenant-Id` header.
   - `Fapi2AuthenticationFilter` rejects any request carrying an unsolicited or malformed `X-Tenant-Id` header with HTTP `403 FORBIDDEN` (`unsolicited_tenant_header`) and always clears `SecurityContextHolder` in a `finally` block to prevent thread-pool context leaks.

3. **Pooling, TLS, Audit, and Runtime Hardening**:
   - `RULE-DB-07` addendum: PostgreSQL connections enforce `sslmode=verify-full`, `prepareThreshold=0`, and PgBouncer `pool_mode = transaction` (`deploy/pgbouncer.ini`).
   - `RULE-SEC-10`: `pgAudit` extension bootstrap and JPA `ComplianceAuditEntityListener` (`@PrePersist`, `@PreUpdate`, `@PreRemove`) provide compliance audit trails.
   - `RULE-K8S-01`: `Dockerfile` runtime stage uses a pinned, shell-free distroless Java 25 JRE image (`nonroot`).

## Consequences

- Single-institution deployments remain simple while eliminating superuser/RLS-bypass risk at the database role layer.
- Unsolicited or spoofed `X-Tenant-Id` headers fail closed with `403 Forbidden`.
- If multi-tenancy is introduced later, this ADR must be superseded and `ENABLE/FORCE ROW LEVEL SECURITY` applied to every tenant-scoped table.
