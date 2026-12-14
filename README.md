# MasruFi Framework

Sharia-compliant Islamic financing domain and bounded `MSF` (`MasruFi`) agentic financing service implementing Murabaha (`MSF-J1` / `LN-19`), Musharakah, Ijarah, Salam, Istisna, and Qard Hassan using Domain-Driven Design, Hexagonal Architecture, FAPI2 security, and CloudEvents `1.0` outbox delivery.

## 1. Point of View and value pitch

- **Point of view:** Built for Islamic finance product owners, Sharia Supervisory Board auditors, and MasruFi (`MSF`) engineering squads who need deterministic, auditable Sharia-compliant financing execution without cross-family coupling or opaque AI decisions.
- **Business value:** Enables autonomous agent-assisted Murabaha financing inside strict family-local mandates (`scope`, per-transaction/daily caps, asset allow-lists, expiry, immediate revocation) while guaranteeing fail-closed versioned Sharia rule screening and mandatory human-in-the-loop (HITL) contract signature before any repayment obligation is activated.
- **Product value:** Delivers a contract-first OpenAPI `3.1.0` REST boundary, AsyncAPI `3.0.0` CloudEvents `1.0` outbox (`amanahfi.islamic.events`), 24-hour `Idempotency-Key` replay/conflict safety, and integer minor-unit deferred repayment schedules (`sum(installments) == totalSaleMinor`).

## 2. Exposed services and contracts

The table below reflects [`api-manifest.yaml`](api-manifest.yaml) and the repository's OpenAPI / AsyncAPI contracts. Automated CI drift validation against Api-Souq-Plus (`COPUR/Api-Souq-Plus`) remains gated on `PLT-76` / `PLT-80`.

| Service | Interface (REST / event / MCP) | Version | Exposure (public / partner / internal) | Spec (Swagger / OpenAPI / AsyncAPI / MCP) | ASP catalog |
|---|---|---|---|---|---|
| `msf-murabaha-api` | REST (OpenAPI 3.1.0) | `1.0.0` | `partner` | [`docs/contracts/openapi/msf-murabaha-v1.yaml`](docs/contracts/openapi/msf-murabaha-v1.yaml) · [`docs/api/openapi.yml`](docs/api/openapi.yml) | Manifest [`api-manifest.yaml`](api-manifest.yaml) (ASP sync pending `PLT-76`; root spec aligned `MSF-19`) |
| `msf-ai-assistant-api` | REST (OpenAPI 3.1.0) | `1.0.0` | `internal` | [`docs/contracts/openapi/msf-ai-assistant-v1.yaml`](docs/contracts/openapi/msf-ai-assistant-v1.yaml) | Manifest [`api-manifest.yaml`](api-manifest.yaml) (ASP sync pending `PLT-76`) |
| `msf-loans-api` | REST (OpenAPI 3.1.0) | `1.0.0` | `internal` | [`docs/contracts/openapi/msf-loans-v1.yaml`](docs/contracts/openapi/msf-loans-v1.yaml) | Manifest [`api-manifest.yaml`](api-manifest.yaml) (ASP sync pending `PLT-76`) |
| `msf-murabaha-events` | event (AsyncAPI 3.0.0 / CloudEvents 1.0) | `1.0.0` | `internal` | [`docs/contracts/asyncapi/msf-murabaha-events-v1.yaml`](docs/contracts/asyncapi/msf-murabaha-events-v1.yaml) | Manifest [`api-manifest.yaml`](api-manifest.yaml) (ASP sync pending `PLT-76`) |
| `msf-security-audit-events` | event (AsyncAPI 3.0.0 / CloudEvents 1.0) | `1.0.0` | `internal` | [`docs/contracts/asyncapi/msf-security-audit-events-v1.yaml`](docs/contracts/asyncapi/msf-security-audit-events-v1.yaml) | Manifest [`api-manifest.yaml`](api-manifest.yaml) (ASP sync pending `PLT-76`) |
| `msf-loan-events` | event (AsyncAPI 3.0.0 / CloudEvents 1.0) | `1.0.0` | `internal` | [`docs/contracts/asyncapi/msf-loan-events-v1.yaml`](docs/contracts/asyncapi/msf-loan-events-v1.yaml) | Manifest [`api-manifest.yaml`](api-manifest.yaml) (ASP sync pending `PLT-76`) |

## 3. ASP registration (Api-Souq-Plus)

- **Manifest:** [`api-manifest.yaml`](api-manifest.yaml) at repository root (`service: masrufi-msf-murabaha`, `productFamily: MSF`).
- **Last registered:** Not yet pushed to `COPUR/Api-Souq-Plus` — in-repo manifest committed under `MSF-15`; external ASP portal registration remains gated on `PLT-76` / `PLT-80`.
- **How it stays current:** Producer repo contracts (`docs/contracts/openapi/*.yaml` and `docs/contracts/asyncapi/*.yaml`) remain the single source of truth; once `PLT-76` scoped GitHub App sync is enabled, pushes to `main` and release tags will idempotently reconcile ASP shards without cross-repo PATs.

## 4. Architecture Vision (BDAT)

- **Vision last reviewed:** `2026-12-05 Asia/Dubai` — Business: pending `business-architect` formal sign-off (`MSF-15`); Data: pending `data-architect` sign-off; Application: `application-architect` (`MSF-15` delivery); Technology: pending `technology-architect` & `cicd-devsecops` sign-off. Next review due `2027-03-05` (90 days).
- **Diagrams and specs:** [`docs/contracts/openapi/msf-murabaha-v1.yaml`](docs/contracts/openapi/msf-murabaha-v1.yaml), [`docs/contracts/asyncapi/msf-murabaha-events-v1.yaml`](docs/contracts/asyncapi/msf-murabaha-events-v1.yaml), and [`docs/`](docs).

```mermaid
flowchart LR
    Agent["MSF Agent (Bearer + DPoP + FAPI2)"] -->|"POST /requests (Idempotency-Key)"| Mandate["AgentMandate Gate\n(scope, caps, allow-list, expiry, revoke)"]
    Mandate -->|"REQUESTED + audit"| Sharia["Versioned Sharia Screening\n(sharia-board-rules.json)"]
    Sharia -->|"SHARIA_APPROVED (fail-closed)"| Contract["Asset Purchase & Cost-Plus Contract\n(PENDING_HUMAN_SIGNATURE)"]
    Human["Human Signer (ROLE_HUMAN_SIGNER)"] -->|"POST /sign (HITL Gate)"| Signed["CONTRACT_SIGNED"]
    Signed -->|"POST /schedule"| Schedule["Deterministic Integer Minor-Unit Schedule\n(SCHEDULE_ACTIVE)"]
    Mandate & Sharia & Contract & Signed & Schedule -->|"confirmed publish"| Outbox["amanahfi.islamic.events\n(CloudEvents 1.0 + traceparent + mandateid)"]
```

### 4.1 Business (owner: `business-architect`)

- **Current state:** Implements `MSF-J1` (`LN-19`) end-to-end Murabaha financing journey strictly inside the `MSF` bounded context alongside existing core Islamic product aggregates (`MurabahaContract`, `MusharakahPartnership`, `IjarahLease`, `SalamContract`, `IstisnaContract`, `QardHassanLoan`). Sharia board screening parameters are externalized in `sharia/sharia-board-rules.json` (`SB-MUR-2026.1`), and human signature (`ROLE_HUMAN_SIGNER`) is strictly required before repayment scheduling.
- **Target vision:** Full `MSF` self-owned Islamic financing product family (`MSF-J1` Murabaha plus Wakalah/Ijara/Musharakah journeys) with Sharia Supervisory Board governance workflows, self-hosted PAdES contract assembly (`msf-contract-signing` `DEC`-gated), and zero cross-family runtime coupling.
- **Gaps:** Formal Sharia Supervisory Board fatwa ratification workflow for additional rule versions; `DEC`-gated self-hosted PDF/A PAdES e-sign service integration; `business-architect` formal depth-5 brief sign-off.

### 4.2 Data (owner: `data-architect`)

- **Current state:** Monetary amounts for the `MSF-J1` journey use exact `int64` minor units + ISO 4217 `currency`; outbox events emit CloudEvents `1.0` headers (`ce_id`, `ce_type`, `ce_specversion`, `ce_source`, `ce_time`, `traceparent`, `mandateid`) onto `amanahfi.islamic.events` with strictly typed `additionalProperties: false` schemas verified by `json-schema-validator`.
- **Target vision:** Persistent PostgreSQL tables for `agent_mandates`, `murabaha_cases`, `sharia_rule_versions`, `idempotency_records` (24h TTL), and transactional `outbox_events` with Flyway migrations and Kafka producer relay.
- **Gaps:** Flyway migrations & JPA persistence backing for `AgentMandate`, `MurabahaFinancingCase`, and durable `OutboxEvent` table (currently in-memory for the CI slice); Postgres `17.11-alpine` + Redis `8.6.3-alpine` live integration test profile.

### 4.3 Application (owner: `application-architect`)

- **Current state:** Thin `MurabahaJourneyController` (`/api/v1/msf/*`, zero `Map<String, Object>`), RFC 9457 `MurabahaExceptionHandler`, `MurabahaJourneyService` with 24h `IdempotencyStore` (replay + `409` conflict + failure compensation), `ResourceShariaRuleCatalog`, and `InMemoryOutboxPublisherAdapter` awaiting publish confirmation.
- **Target vision:** Wire Kafka transactional outbox relay for `amanahfi.islamic.events` with `CooperativeStickyAssignor`, manual ack, and DLT; extend journey orchestration to Ijarah, Salam, Istisna, and Musharakah under the same mandate + HITL pattern.
- **Gaps:** Kafka broker outbox relay wiring and self-hosted PAdES e-sign adapter behind an ACL port.

### 4.4 Technology (owner: `technology-architect`; `cicd-devsecops` for the pipeline)

- **Current state:** Java `21`, Spring Boot `3.4.3`, `io.spring.dependency-management` `1.1.7`, Spring Security stateless FAPI2 filter (`Bearer` + `DPoP` + `X-FAPI-Interaction-ID` UUID) + `@PreAuthorize`, JaCoCo `>= 0.86` LINE gate in `build.gradle`, pinned `postgres:17.11-alpine` & `redis:8.6.3-alpine` in `docker-compose.yml` & Kubernetes manifest.
- **Target vision:** Full CI alignment with `EV_PNC_infra-modules` / shared enterprise security gates (Checkstyle, `cvedetector`, `gitleaks` clean baseline) and OpenTelemetry distributed tracing export.
- **Gaps:** Legacy doc files (`docs/API_REFERENCE_GUIDE.md`, `docs/architecture/overview/*`) still contain pre-existing sample token strings flagged by full-repo `gitleaks` (`0` leaks on `MSF-15` commit range); `gradle-wrapper.jar` absent in repo (`ci.yml` invokes `gradle clean check --no-daemon`).

## 5. Domain position, rules, KPIs and compliance

- **Domain position:** `MSF` (`MasruFi`) / `Islamic Finance` / `Murabaha Financing (MSF-J1 / LN-19)` — strictly bounded inside `MasruFi_Framework` with zero runtime/API/event dependencies on OPF, CBDC, LEND, EVPNC, or DEN.
- **Key business rules:**
  - `MSF-R1` (`LN-19` / Versioned Sharia Screening): Financing requests must reference an `APPROVED` rule version in the externalized Sharia rule catalog (`sharia/sharia-board-rules.json`); missing, unknown, or `DRAFT`/`SUSPENDED` versions fail closed (`422 Unprocessable Entity`). Agents never invent Sharia rulings.
  - `MSF-R2` (Family-Local Mandate): Every agent step checks mandate `scope`, `customerId`, `allowedAssetCategories`, per-transaction & daily minor-unit caps, expiry, and immediate revocation.
  - `MSF-R3` (Mandatory HITL Human Signature): Contract execution requires `ROLE_HUMAN_SIGNER` (`403` if attempted by an agent) and must transition to `CONTRACT_SIGNED` before schedule generation (`409` otherwise).
  - `MSF-R4` (Deterministic Minor-Unit Schedule): `totalSaleMinor = costPriceMinor + markupMinor`; integer division distributes remainder across initial installments so `sum(installments) == totalSaleMinor` with zero rounding drift.
  - `MSF-R5` (24h Idempotency & CloudEvents Outbox): Mutating commands require `Idempotency-Key` (24h replay / `409` conflict, compensated on failure) and emit `evt.msf.murabaha.*` + `evt.msf.murabaha.audit.v1` events onto `amanahfi.islamic.events` with CloudEvents `1.0` headers + non-zero `traceparent` + `mandateid`.
- **KPIs:** Sharia Screening Pass/Reject Rate by `ruleVersion`, Mandate Cap/Revocation Block Count, HITL Signature Turnaround Time, Outbox Publish Confirmation Rate (`100%`), Idempotent Replay & Conflict Rate.
- **Regulatory & Governance Notes:** Sharia compliance parameters must originate solely from human Sharia Supervisory Board resolutions (`boardApprovalStatus = APPROVED`). FAPI2 headers (`Authorization`, `DPoP`, `X-FAPI-Interaction-ID`) are enforced fail-closed at the HTTP security boundary.
- **Requirements:** `MSF-15`, `MSF-J1`, `LN-19`, [`docs/contracts/openapi/msf-murabaha-v1.yaml`](docs/contracts/openapi/msf-murabaha-v1.yaml), [`docs/contracts/asyncapi/msf-murabaha-events-v1.yaml`](docs/contracts/asyncapi/msf-murabaha-events-v1.yaml).
- **Business-depth rating:** `4 / 5` (Target `5 / 5`) — last reviewed `2026-12-05 Asia/Dubai` by `application-architect` (`MSF-15` delivery; formal `business-architect` and BDAT layer-owner sign-offs pending). Next pass due `2027-03-05`.

## Getting Started & Verification

```bash
# Run full test suite, AsyncAPI/OpenAPI contract validation, and JaCoCo >= 86% LINE gate
gradle clean check --no-daemon
```
