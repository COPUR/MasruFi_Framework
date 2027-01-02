# ADR: RULE-DB-14 & RULE-SEC-11 Tenancy Applicability and Role Separation

- **Status**: Accepted
- **Date**: 2027-01-02
- **Cards**: MSF-80, MSF-81 (PR #74)
- **Rules**: `RULE-DB-14` (source alias `RULE-MT-08`), `RULE-SEC-11`, `RULE-DB-07` addendum, `RULE-SEC-10`, `RULE-K8S-01`

## Context

`MasruFi_Framework` operates as a **single-institution** Islamic financing platform. All Flyway migrations (`V1..V10__*.sql`) operate within a single institutional boundary with zero `tenant_id` columns.

## Decision

1. **Single-Institution Applicability (`RULE-DB-14`)**:
   - DDL migration owner role (`masrufi_ddl_owner`) is separated from the DML runtime role (`masrufi_app_dml`), which is provisioned with `NOSUPERUSER` and `NOBYPASSRLS` (`V10__governance_roles_and_pgaudit.sql` and `deploy/postgres/init-roles-and-pgaudit.sql`).
   - Any future multi-tenant table MUST enable `ENABLE ROW LEVEL SECURITY` and `FORCE ROW LEVEL SECURITY`, enforce `USING` and `WITH CHECK` via `NULLIF(current_setting('app.current_tenant', true), '')::uuid`, bind tenant context strictly via parameterized `SELECT set_config('app.current_tenant', $1, true)`, and use composite `(tenant_id, id)` primary and foreign keys.

2. **Fail-Closed Tenant Header Guard & Security Context Cleanup (`RULE-SEC-11`)**:
   - `Fapi2AuthenticationFilter` rejects any request carrying an unsolicited or malformed `X-Tenant-Id` header with HTTP `403 FORBIDDEN` (`unsolicited_tenant_header`) and wraps the entire filter execution in a `try/finally` block so `SecurityContextHolder.clearContext()` runs unconditionally on every exit path.
   - `LocalOidcIssuerService` validates discovery `Host` origins against strict loopback-only checks (`isSafeLoopbackOrigin`) to prevent Host-header origin poisoning in local-issuer mode.

3. **Pooling, TLS, Audit, and Runtime Hardening**:
   - `RULE-DB-07` addendum: PostgreSQL connections enforce `sslmode=verify-full`, `prepareThreshold=0`, and PgBouncer `pool_mode = transaction` (`deploy/pgbouncer.ini`).
   - `RULE-SEC-10`: `pgAudit` extension bootstrap and JPA `ComplianceAuditEntityListener` (`@PrePersist`, `@PreUpdate`, `@PreRemove`, with `SecretRedactor` CWE-117/secret sanitization) are registered across all 8 operational JPA persistence entities (`MurabahaFinancingCaseJpaEntity`, `AgentMandateJpaEntity`, `AgentKillSwitchJpaEntity`, `MurabahaPaymentJpaEntity`, `CharityDonationJpaEntity`, `IdempotencyRecordJpaEntity`, `OutboxEventJpaEntity`, `PaymentWaterfallLedgerJpaEntity`).
   - `RULE-K8S-01`: `Dockerfile` runtime stage uses pinned, shell-free distroless Java 25 LTS (`gcr.io/distroless/java25-debian13:nonroot`) with a native `HEALTHCHECK` delegating to the JaCoCo-measured `ContainerHealthProbe`.
