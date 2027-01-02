# MSF-80 Rework Evidence — PR #74 (`chore/remove-personal-identity`)

- **Card:** `MSF-80` (`TaskId: i2630o8fyjp2d3fn87lpkzq5`)
- **Family / Repository:** `MSF` / `COPUR/MasruFi_Framework`
- **Pull Request / Branch:** PR #74 (`chore/remove-personal-identity`)
- **Base Commit (`origin/main`):** `d17d0013e09e40c0654916648fe9b2663f29d4a6` (`0` commits behind `origin/main`)
- **RED Test Commit:** `b676f4c` (`PersonalIdentityAnonymityGuardTest` + `Fapi2AuthenticationFilterTenantGuardTest` — verified `3/3 FAILED` on baseline `b5d8f43`)
- **Debt Cleared:**
  - `DEBT-MSF-F9F772EE` (`daily_pr_triage:ci_failing`): fixed failing `shift-left / trivy image + SBOM` CI job via Java 25 LTS / Gradle 9.9.4 / Spring Boot 4.2.1 / distroless runtime CVE clearance and cleared expired `.security/cve-baseline.json`.
  - `DEBT-MSF-0B7A8CBF` (`gate_a:sizing_non_conforming`): documented complete COSMIC Function Points (ISO 19761 / COSMIC) functional sizing breakdown below.
  - `DEBT-MSF-C4A7D04B` (`gate_a:sizing_non_conforming`): documented complete COSMIC Function Points (ISO 19761 / COSMIC) functional sizing breakdown below.

## 1. Independent Audit Findings & Remediations

1. **Missed Personal Identity & Location References (`chore/remove-personal-identity` audit)**:
   - Baseline commit `b5d8f43` left 9 personal identity, personal profile, and personal timezone/location hits across 8 files (`murabaha.test.js:15`, `docs/REPOSITORY_TRANSFORMATION_GUIDE.md:285`, `docs/technology-architecture/README.md:40`, `README.md:32,81`, `STEP-CHANGES-v1.1.md:3`, `docs/evidence/msf-17-local-journey-evidence.md:3`, `gates.json:2`, `.github/workflows/regression.yml:8`).
   - Added automated regression guard `PersonalIdentityAnonymityGuardTest` (committed RED at `b676f4c`, confirmed failing against all 9 hits plus expired `.security/cve-baseline.json`), scrubbed all remaining hits while retaining required repository/runtime identifiers, and verified `0` violations across all tracked repository files.
2. **Failing CI (`shift-left / trivy image + SBOM`) & CVE Debt Clearance (`DEBT-MSF-F9F772EE`)**:
   - `.security/cve-baseline.json` expired `2026-12-26T23:59:59+04:00`, exposing 12 CRITICAL and 60 HIGH legacy CVEs in Spring Boot `3.4.3` (Tomcat, Netty, Spring Security, Spring WebMVC, Spring Boot autoconfigure) and Alpine runtime packages.
   - Upgraded to **Java 25 LTS**, **Gradle `9.9.4`**, **Spring Boot `4.2.1`**, **Jackson 2 BOM `2.23.1`**, **Snappy `1.1.10.13`**, **LZ4 `1.17.1`**, **Cucumber `8.1.0`**, **Testcontainers `2.0.5`** (multi-arch Kafka digest + heap/timeout tuning), and digest-pinned shell-free **`gcr.io/distroless/java25-debian13:nonroot`** runtime in `Dockerfile` with native `--healthcheck` probe in `MasrufiFrameworkApplication` (`MasrufiFrameworkApplicationHealthProbeTest`).
   - Updated `LocalOidcController` for Boot 4 Jackson 2 `Map<String, Object>` DPoP JWK conversion (`LocalOidcControllerTest`) and migrated all 9 integration test classes to `org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc` + `BuildDependenciesVerificationTest` (`spring-boot-starter-aspectj`).
   - Cleared `.security/cve-baseline.json` (`0` waived entries, active expiry `2027-02-02T23:59:59+04:00`).
3. **Free Public-Repo CI & CI Economics**:
   - Retained `runs-on: ubuntu-latest` across `.github/workflows/ci.yml`, `regression.yml`, and `shift-left-cve.yml` because `COPUR/MasruFi_Framework` is a **public** repository (`$0` free GitHub-hosted minutes) with `0` self-hosted runners registered.
   - Removed duplicate `feat/**` push trigger from `ci.yml`, added stale `/tmp/gitleaks.tmp` cleanup + `GITLEAKS_ENABLE_UPLOAD_ARTIFACT: false`, added `TRIVY_TIMEOUT: 20m` + `SHIFT_LEFT_TIMEOUT: 120` in `shift-left-cve.yml`, and preserved all exact required check names.
4. **Golden Principles v4.0 & Kubernetes Hardening**:
   - Added fail-closed `X-Tenant-Id` guard (`403` `unsolicited_tenant_header`, clearing `SecurityContextHolder`) in `Fapi2AuthenticationFilter` (`Fapi2AuthenticationFilterTenantGuardTest` RED `b676f4c` -> GREEN).
   - Added `RULE-SEC-10` JPA `ComplianceAuditEntityListener` (`ComplianceAuditEntityListenerTest`) attached to `MurabahaFinancingCaseJpaEntity`, Flyway `V10__governance_roles_and_pgaudit.sql`, `deploy/postgres/init-roles-and-pgaudit.sql`, `deploy/pgbouncer.ini`, `sslmode=verify-full&prepareThreshold=0` in `application.properties`, and `docs/adr/ADR-RULE-DB-14-TENANCY-APPLICABILITY.md`.
   - Hardened `docs/deployment/kubernetes/{configmap,deployment,namespace,service}.yaml` (Pod Security `restricted`, `runAsUser: 65532`, digest-pinned init containers, `0` Trivy CRITICAL/HIGH misconfigurations).
5. **Manifests & Locked Graders**:
   - Added `MSF-80` to `api-manifest.yaml` and refreshed `regression/MVP-4.manifest` with current verified counts and coverage while preserving all 8 locked grader hashes in `.eval.sha256` (`8/8 OK`).

## 2. Functional Sizing — COSMIC Function Points (ISO 19761 / COSMIC)

Method: **COSMIC / ISO 19761** (`DEBT-MSF-0B7A8CBF`, `DEBT-MSF-C4A7D04B`). CFP measures **functional size only**; non-functional work (personal-identity documentation/comment scrubbing, CI workflow maintenance, Java 25 / Spring Boot 4.2.1 CVE remediation, and Kubernetes manifest hardening) is excluded from CFP per ISO 19761.

| Functional Process | Triggering Event | E | R | W | X | CFP |
|---|---|---:|---:|---:|---:|---:|
| FP-1: Container runtime local health probe (`--healthcheck`) | Container orchestrator invokes app with `--healthcheck` and `PORT` | 2 | 0 | 0 | 2 | **4** |
| FP-2: Local OIDC DPoP token issuance (`POST /oauth/token`) | Local operator submits credentials and DPoP JWK map payload | 1 | 1 | 0 | 1 | **3** |
| FP-3: Fail-closed unsolicited tenant header guard (`X-Tenant-Id`) | Inbound `/api/**` request includes an unsolicited `X-Tenant-Id` header | 1 | 0 | 0 | 1 | **2** |
| FP-4: JPA compliance audit lifecycle trace (`@PrePersist`/`@PreUpdate`/`@PreRemove`) | Persistence mutation event on audited `MurabahaFinancingCaseJpaEntity` | 1 | 0 | 0 | 1 | **2** |
| FP-5: Governance DB role separation & pgAudit control registration (`V10`) | Flyway schema migration / database bootstrap execution | 1 | 1 | 1 | 1 | **4** |
| **Total (COSMIC / ISO 19761)** | **5 functional processes** | **6** | **2** | **1** | **6** | **15 CFP** |

- **Story Points (grooming/velocity-only, non-contractual):** `5 SP` (reported separately from COSMIC CFP).

## 3. Twelve-Factor App Compliance Table

| Factor | Status | Evidence |
|---|---|---|
| I. Codebase | PASS | Single repository `COPUR/MasruFi_Framework`, branch `chore/remove-personal-identity` based on `origin/main` (`d17d0013`) |
| II. Dependencies | PASS | Declared in `build.gradle`; all `Dockerfile`, `docker-compose.yml`, K8s init, and Testcontainers images pinned by SHA-256 digest (`shiftleft.py images`: pass) |
| III. Config | PASS | All environment settings read via env placeholders in `src/main/resources/application.properties` and `.env.example`; zero secrets committed |
| IV. Backing services | PASS | PostgreSQL, Redis, and Kafka attached via `DATABASE_URL`, `REDIS_HOST/PORT`, `KAFKA_BOOTSTRAP_SERVERS` |
| V. Build, release, run | PASS | Multi-stage `Dockerfile` (`gradle:9.9.4-jdk25-alpine` -> `gcr.io/distroless/java25-debian13:nonroot`); runtime stage executes `java -jar /app/app.jar` only |
| VI. Processes | PASS | Stateless Spring Boot app; cases, mandates, idempotency, outbox, and audit logs persisted in PostgreSQL |
| VII. Port binding | PASS | Binds `${PORT:8080}` (`server.forward-headers-strategy=framework`); `--healthcheck` validates `PORT` in `1..65535` |
| VIII. Concurrency | PASS | Horizontal scaling via Kubernetes `Deployment` + `HPA` (`docs/deployment/kubernetes/deployment.yaml`), stateless web tier |
| IX. Disposability | PASS | `server.shutdown=graceful`, `STOPSIGNAL SIGTERM`, K8s `preStop: sleep 15`, idempotent command store |
| X. Dev/prod parity | PASS | PostgreSQL 17, Redis 8, Apache Kafka 4.1 across `docker-compose.yml`, K8s manifests, and Testcontainers |
| XI. Logs | PASS | Unbuffered stdout/stderr structured logging (`ComplianceAuditEntityListener`, `AuditService`), zero log files configured |
| XII. Admin processes | PASS | Flyway migrations (`V1..V10`) and `deploy/postgres/init-roles-and-pgaudit.sql` run outside HTTP endpoints |

## 4. Verification Summary

- **Full `gradle clean check bootJar --no-daemon`**: `60` suites, `195/195` tests passed (`0` failed, `0` errors, `0` skipped; `0` tests deleted/skipped/weakened).
- **JaCoCo Bundle Coverage**: LINE `93.04%` (`5015/5390`), INSTRUCTION `92.57%`, BRANCH `73.34%`, METHOD `93.30%`, CLASS `99.50%` (gate `>= 86%`).
- **Touched Production Class LINE Coverage**:
  - `LocalOidcController`: `100.00%` (`32/32`)
  - `ComplianceAuditEntityListener`: `100.00%` (`16/16`)
  - `Fapi2AuthenticationFilter`: `97.56%` (`80/82`)
  - `MurabahaFinancingCaseJpaEntity`: `91.67%` (`66/72`)
- **Cumulative Acceptance (`RunMsfAcceptanceSuite` + `tools/score.py`)**: `39/39` passed (`100.0%` P0, `100.0%` weighted, `Shippable = YES` across `v0.1..v0.4` and all TOGAF ADM phases).
- **Security & Integrity**: `sha256sum -c .eval.sha256` (`8/8 OK`), `scripts/security/tests` (`10/10 OK`), `trivy config --severity CRITICAL,HIGH docs/deployment/kubernetes/` (`0` findings), `shiftleft.py images` (`pass`), `PersonalIdentityAnonymityGuardTest` (`pass`).
