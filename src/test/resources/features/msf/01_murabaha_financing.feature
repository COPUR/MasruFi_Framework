# Repo: COPUR/MasruFi_Framework, PR #3 OPEN (feat/msf-15-murabaha-journey @07974c00), not on main yet
#   docs/contracts/openapi/msf-murabaha-v1.yaml: POST /api/v1/msf/murabaha/requests, POST .../{caseId}/screen,
#   POST .../{caseId}/contract, POST .../{caseId}/sign, POST .../{caseId}/schedule, GET .../{caseId}, GET /api/v1/msf/murabaha/outbox
#   docs/contracts/asyncapi/msf-murabaha-events-v1.yaml: evt.msf.murabaha.requested.v1, .sharia-screened.v1, .contract-prepared.v1,
#   .contract-signed.v1, .schedule-generated.v1, .audit.v1 (channel amanahfi.islamic.events)
# Kaneo: MSF-15 (MSF-J epic, in review), MSF-12 (integration tests)
@mvp @msf @MSF-J1 @UC-LN-19
Feature: Murabaha financing journey
  As a customer who prefers Sharia-compliant finance
  I want my agent to request murabaha financing that is screened, contracted and scheduled
  So that I get financing without riba and with a clear repayment plan

  Background:
    Given the "MSF" acceptance stack is running in Testcontainers
    And the Sharia board rule catalogue version "2026.1" is "APPROVED"
    And a family mandate "M-1" for agent "agent-1" with per-transaction cap "200000.00" AED and daily cap "200000.00" AED

  @p0 @e2e @smoke @mvp-v0.1
  Scenario: Request, screen, contract, human signature and schedule
    When the agent requests murabaha financing for asset "car" costing "100000.00" AED under mandate "M-1"
    And the request passes Sharia screening
    And a murabaha contract with markup "8000.00" AED is prepared
    And a human signer signs the contract
    And the repayment schedule is generated for 24 months
    Then the schedule instalments sum to "108000.00" AED
    And events "evt.msf.murabaha.requested.v1,evt.msf.murabaha.sharia-screened.v1,evt.msf.murabaha.contract-signed.v1,evt.msf.murabaha.schedule-generated.v1" are published in order

  @p0 @regression @mvp-v0.2
  Scenario: The agent cannot sign on the customer's behalf
    Given a murabaha contract is prepared for case "CASE-1"
    When the agent signs the contract for case "CASE-1"
    Then the response status is 403

  @p0 @regression @mvp-v0.2
  Scenario: Schedule cannot be generated before signature
    Given a murabaha contract is prepared for case "CASE-2"
    When the repayment schedule is requested for case "CASE-2"
    Then the response status is 409

  @p0 @regression @mvp-v0.2
  Scenario Outline: Sharia screening fails closed
    Given the Sharia board rule catalogue version "<version>" is "<state>"
    When the agent requests murabaha financing for asset "<asset>" costing "50000.00" AED under mandate "M-1"
    Then the screening outcome is "<outcome>"
    And no event "evt.msf.murabaha.contract-prepared.v1" is published

    Examples:
      | version | state    | asset   | outcome  |
      | 2026.1  | APPROVED | alcohol | REJECTED |
      | 2026.2  | DRAFT    | car     | BLOCKED  |

  @p1 @regression @mvp-v0.3
  Scenario Outline: Mandate limits and revocation are enforced
    Given the mandate "M-1" is <mandate_state>
    When the agent requests murabaha financing for asset "car" costing "<amount>" AED under mandate "M-1"
    Then the response status is <status>

    Examples:
      | mandate_state | amount    | status |
      | active        | 250000.00 | 422    |
      | revoked       | 10000.00  | 403    |

  @p1 @regression @mvp-v0.3
  Scenario: Repeated request with the same idempotency key creates one case
    When the agent requests murabaha financing for asset "car" costing "100000.00" AED under mandate "M-1"
    And the same request is replayed with idempotency key "MUR-1"
    Then the replay returns the original result without a second side effect

  @p1 @e2e @mvp-v0.3
  Scenario: Mandate revoked mid-journey cancels the case (compensation)
    # GAP: PR #3 has mandate revoke (POST /api/v1/msf/mandates/{mandateId}/revoke) but no case cancellation endpoint or event
    Given a murabaha contract is prepared for case "CASE-4"
    When the mandate "M-1" is revoked before signature
    Then case "CASE-4" has status "CANCELLED"
    And an event "evt.msf.murabaha.audit.v1" is published with CloudEvents headers
