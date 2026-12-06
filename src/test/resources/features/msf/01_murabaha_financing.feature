# Repo: COPUR/MasruFi_Framework, MVP-1 merged on main (#3, #4, #8, #9 merged; live at http://127.0.0.1:18200/dashboard/)
#   docs/contracts/openapi/msf-murabaha-v1.yaml: POST /api/v1/msf/murabaha/requests, POST .../{caseId}/screen,
#   POST .../{caseId}/contract, POST .../{caseId}/sign, POST .../{caseId}/schedule, GET .../{caseId}, GET /api/v1/msf/murabaha/outbox
#   docs/contracts/asyncapi/msf-murabaha-events-v1.yaml: evt.msf.murabaha.requested.v1, .sharia-screened.v1, .contract-prepared.v1,
#   .contract-signed.v1, .schedule-generated.v1, .audit.v1 (channel amanahfi.islamic.events)
# Kaneo: MSF-15 (MSF-J1), MSF-17 (dashboard + E2E), MSF-12 (integration tests)
# Steps v1.1 (STEP-CHANGES-v1.1.md): @e2e Given steps drive the real API in order (no fixture shortcuts)
@mvp @msf @MSF-J1 @UC-LN-19
Feature: Murabaha financing journey
  As a customer who prefers Sharia-compliant finance
  I want my agent to request murabaha financing that is screened, contracted and scheduled
  So that I get financing without riba and with a clear repayment plan

  Background:
    Given the "MSF" acceptance stack is running
    And Sharia rule catalogue "2026.1" is in state "APPROVED"
    And mandate "M-1" lets agent "agent-1" spend up to 200000.00 AED per transaction and 200000.00 AED per day

  @p0 @e2e @smoke @mvp-v0.1
  Scenario: Request, screen, contract, human signature and schedule
    Given the agent has requested murabaha financing for a "car" costing 100000.00 AED under mandate "M-1"
    And the request has passed Sharia screening
    And a murabaha contract with a markup of 8000.00 AED has been prepared
    And a human signer has signed the contract
    When the repayment schedule is generated for 24 months
    Then the schedule instalments sum to 108000.00 AED
    And events "evt.msf.murabaha.requested.v1,evt.msf.murabaha.sharia-screened.v1,evt.msf.murabaha.contract-signed.v1,evt.msf.murabaha.schedule-generated.v1" are emitted in that order

  @p0 @regression @mvp-v0.2
  Scenario: The agent cannot sign on the customer's behalf
    Given a murabaha contract has been prepared for case "CASE-1"
    When the agent signs the contract for case "CASE-1"
    Then the request is forbidden

  @p0 @regression @mvp-v0.2
  Scenario: Schedule cannot be generated before signature
    Given a murabaha contract has been prepared for case "CASE-2"
    When the repayment schedule is requested for case "CASE-2"
    Then the request is rejected as a conflict

  @p0 @regression @mvp-v0.2
  Scenario Outline: Sharia screening fails closed
    Given Sharia rule catalogue "<version>" is in state "<state>"
    When the agent requests murabaha financing for a "<asset>" costing 50000.00 AED under mandate "M-1"
    Then the screening outcome is "<outcome>"
    And no event "evt.msf.murabaha.contract-prepared.v1" is emitted

    Examples:
      | version | state    | asset   | outcome  |
      | 2026.1  | APPROVED | alcohol | REJECTED |
      | 2026.2  | DRAFT    | car     | BLOCKED  |

  @p1 @regression @mvp-v0.3
  Scenario Outline: Mandate limits and revocation are enforced
    Given mandate "M-1" is in state "<mandate_state>"
    When the agent requests murabaha financing for a "car" costing <amount> AED under mandate "M-1"
    Then the request is <outcome>

    Examples:
      | mandate_state | amount    | outcome   |
      | active        | 250000.00 | rejected  |
      | revoked       | 10000.00  | forbidden |

  @p1 @regression @mvp-v0.3
  Scenario: Repeated request with the same idempotency key creates one case
    # Idempotency-Key "MUR-1" is set by the step code
    Given the agent has requested murabaha financing for a "car" costing 100000.00 AED under mandate "M-1"
    When the same request is retried
    Then the retry returns the original outcome without a second side effect

  @p1 @e2e @mvp-v0.3 @gap
  Scenario: Mandate revoked mid-journey cancels the case (compensation)
    # GAP: mandate revoke already exists (POST /api/v1/msf/mandates/{mandateId}/revoke); case cancellation / CANCELLED transition is added by 05_msf_j2_cancel.feature (MSF-23 / MSF-19)
    Given a murabaha contract has been prepared for case "CASE-4"
    When mandate "M-1" is revoked before signature
    Then case "CASE-4" has status "CANCELLED"
    And an event "evt.msf.murabaha.audit.v1" is emitted
