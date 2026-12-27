@UC-MSF-07 @MSF-FS-07 @MSF-F08 @mvp-5
Feature: MasruFi_Framework golden principles additions
  Scenario: Applicability ADR, role split, pooling, TLS, audit, and tenant guard apply
    Given docs/adr/, Flyway migrations, datasource/PgBouncer config, and Fapi2AuthenticationFilter
    When governance checks execute
    Then RULE-DB-14/SEC-11 ADR, NOSUPERUSER NOBYPASSRLS, verify-full, prepareThreshold=0, pool_mode=transaction, pgAudit/JPA audit, and 403 X-Tenant-Id guard with finally cleanup apply
