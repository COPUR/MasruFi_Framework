# MasruFi Six Islamic Financing Contracts — Service & Target-Repo Migration Roadmap (`MSF-14`)

## 1. Bounded-Context Architecture & Target Service Strategy

`COPUR/MasruFi_Framework` owns the Sharia-compliant financing domain models, persistence ports, FAPI 2.0 + RFC 9449 DPoP security filters, and CloudEvents 1.0 outbox primitives. Extracting the runtime application and REST layer into the dedicated **Islamic Financing Service** repository follows the **Strangler Fig** pattern so production journeys remain zero-downtime and strictly bounded inside the `MSF` family:

- **API Contract First**: Every contract endpoint is specified in OpenAPI 3.1 (`docs/contracts/openapi/msf-murabaha-v1.yaml` and `docs/api/openapi.yml`) before controller rollout, paired with AsyncAPI 3.0.0 CloudEvents definitions under `docs/contracts/asyncapi/`.
- **Security & Dual-Control Invariants**: External callers authenticate via FAPI 2.0 OAuth 2.0 bearer JWT + RFC 9449 ES256 `DPoP`, require a canonical `X-FAPI-Interaction-ID` UUID, supply `Idempotency-Key` / `X-Idempotency-Key` on mutating commands, and enforce `ROLE_HUMAN_SIGNER` dual-control before binding financial commitments.
- **Persistence & Messaging**: PostgreSQL persistence via Flyway versioned migrations (`ddl-auto=validate`) and transactional outbox publishing (`JpaOutboxPublisherAdapter` / `KafkaOutboxPublisherAdapter`) without shared cross-family runtime dependencies.

## 2. Migration Sequence & Lifecycle Status of All Six Models

| Order | Contract Model | AAOIFI Standard | Domain Model & Repository Port | Current Stage | Target Service Extraction Step |
| --- | --- | --- | --- | --- | --- |
| 1 | **Murabaha** | FAS-2 / FAS-28 | `MurabahaContract` / `MurabahaContractRepository` | `PRODUCTION_E2E` (`MurabahaJourneyService`, `/api/v1/msf/murabaha/requests`) | Extract `MurabahaJourneyService`, `MurabahaJourneyController`, and `db/migration` V1–V3 tables via Strangler routing behind `/api/v1/msf/murabaha/**`; run cumulative MVP-1..MVP-4 Playwright & Cucumber gate (`27/27`). |
| 2 | **Qard Hassan** | SS-19 | `QardHassanLoan` / `QardHassanLoanRepository` | `SERVICE_API_LIVE` (`LoanService`, `/api/v1/loans`) | Align `/api/v1/loans` under `/api/v1/msf/qard-hassan/**` compatibility alias, unify `FinancialIdempotencyService` + `PaymentAllocationWaterfallService`, and verify zero-interest invariants. |
| 3 | **Ijarah** | FAS-8 / FAS-32 | `IjarahLease` / `IjarahLeaseRepository` | `DOMAIN_PORT_READY` | Add Flyway lease-asset ownership & rental schedule tables, `IjarahLeaseService` (asset acquisition -> lease approval -> rental schedule -> ownership transfer), CloudEvents `evt.msf.ijarah.*`, and E2E journey test. |
| 4 | **Musharakah** | FAS-4 / SS-12 | `MusharakahPartnership` / `MusharakahPartnershipRepository` | `DOMAIN_PORT_READY` | Add capital-ratio & profit/loss distribution ledger service (`MusharakahPartnershipService`), diminishing-equity exit endpoint, and HITL partner approval guard. |
| 5 | **Istisna** | FAS-10 / SS-11 | `IstisnaContract` / `IstisnaContractRepository` | `DOMAIN_PORT_READY` | Add progressive milestone certification service (`IstisnaContractService`), stage-gate disbursement idempotency, and supplier completion audit events. |
| 6 | **Salam** | FAS-7 / SS-10 | `SalamContract` / `SalamContractRepository` | `DOMAIN_PORT_READY` | Add advance payment settlement & deferred commodity delivery verification service (`SalamContractService`) with Sharia board rule-version pinning. |

## 3. Acceptance & Cutover Gates per Wave

1. OpenAPI 3.1 + AsyncAPI 3.0 schemas pass `MasrufiContractSpecTest` (Draft 2020-12, `additionalProperties: false`, zero `nullable: true`).
2. FAPI 2.0 + DPoP fail-closed compliance (`401`/`403`, validated `X-FAPI-Interaction-ID` echo, `gitleaks` clean).
3. Unit, MockMvc integration, Cucumber acceptance, and Playwright UI journey tests green with JaCoCo >= 85% and zero deleted/weakened existing tests.
