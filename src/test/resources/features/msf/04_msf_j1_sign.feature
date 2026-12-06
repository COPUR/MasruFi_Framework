# Repo: COPUR/MasruFi_Framework (MVP-2 MSF-J1-SIGN, v0.2, 9 pts)
#   UI: /dashboard/ (FAPI2/DPoP WebCrypto auth + Murabaha operator/signer workflow)
#   API: POST /api/v1/msf/murabaha/requests, POST .../{caseId}/screen, POST .../{caseId}/contract,
#        POST .../{caseId}/sign, POST .../{caseId}/schedule, GET .../{caseId}, GET /api/v1/msf/murabaha/outbox
#   Rules: src/main/resources/sharia/sharia-board-rules.json (SB-MUR-2026.1 APPROVED, SB-MUR-2025.0-DRAFT DRAFT)
#   Kaneo: MVP2-MSF
@mvp2 @MSF-J1-SIGN @msf @UC-LN-19 @p0 @e2e
Feature: Murabaha human-only signature, schedule gating, and fail-closed Sharia screening
  As a Sharia-compliant financing customer
  I want only a human signer to execute the Murabaha contract, schedules gated behind that signature, and failed Sharia screening to stop the case
  So that automated agents cannot bind me to financing or bypass Sharia board governance

  Background:
    Given the "MSF" acceptance stack is running at "/dashboard/"
    And Sharia rule catalogue "SB-MUR-2026.1" is in state "APPROVED"
    And mandate "M-1" lets agent "agent-1" spend up to 200000.00 AED per transaction and 200000.00 AED per day

  @mvp-v0.2
  Scenario: Agent cannot sign a Murabaha contract on the customer's behalf
    Given the agent signs into "/dashboard/" with a DPoP-bound "ROLE_MSF_AGENT" token
    And the agent prepares a Murabaha case for a "car" costing 100000.00 AED with 8000.00 AED markup under rule "SB-MUR-2026.1" reaching status "PENDING_HUMAN_SIGNATURE"
    When the agent attempts to sign the prepared case using the DPoP-bound agent token
    Then the signature request is refused with "403 Forbidden"
    And the case remains in status "PENDING_HUMAN_SIGNATURE"
    And no event "evt.msf.murabaha.contract-signed.v1" is emitted

  @mvp-v0.2
  Scenario: Repayment schedule is refused before human signature
    Given the agent signs into "/dashboard/" with a DPoP-bound "ROLE_MSF_AGENT" token
    And the agent prepares a Murabaha case for a "car" costing 100000.00 AED with 8000.00 AED markup under rule "SB-MUR-2026.1" reaching status "PENDING_HUMAN_SIGNATURE"
    When the agent requests the 24-month repayment schedule for the unsigned case
    Then the schedule request is refused with "409 Conflict"
    And the case remains in status "PENDING_HUMAN_SIGNATURE" with 0 instalments

  @mvp-v0.2
  Scenario: Human customer signs via the UI and 24-month repayment schedule succeeds
    Given the agent has prepared a Murabaha case in status "PENDING_HUMAN_SIGNATURE" for a "car" costing 100000.00 AED with 8000.00 AED markup under rule "SB-MUR-2026.1"
    And the human customer signs the contract in "/dashboard/" with a DPoP-bound "ROLE_HUMAN_SIGNER" token
    When the agent generates the 24-month repayment schedule via "/dashboard/"
    Then the contract reaches status "CONTRACT_SIGNED" with recorded human signer ID and signature reference before scheduling
    And the schedule request succeeds with "200 OK" and status "SCHEDULE_ACTIVE"
    And the schedule instalments sum to 108000.00 AED
    And events "evt.msf.murabaha.requested.v1,evt.msf.murabaha.sharia-screened.v1,evt.msf.murabaha.contract-prepared.v1,evt.msf.murabaha.contract-signed.v1,evt.msf.murabaha.schedule-generated.v1" are emitted in that order

  @mvp-v0.2
  Scenario Outline: Failed Sharia screening stops the case fail-closed
    Given the agent signs into "/dashboard/" with a DPoP-bound "ROLE_MSF_AGENT" token
    And Sharia rule catalogue "<rule_version>" is in state "<catalogue_state>"
    And the agent has requested Murabaha financing for "<asset>" costing 50000.00 AED under rule "<rule_version>"
    When the agent runs Sharia screening and attempts contract preparation for the case
    Then Sharia screening stops the case with outcome "<screening_outcome>", status "<case_status>", and HTTP status <http_status>
    And contract preparation cannot proceed and no event "evt.msf.murabaha.contract-prepared.v1" is emitted

    Examples:
      | rule_version        | catalogue_state | asset   | screening_outcome | case_status     | http_status |
      | SB-MUR-2026.1       | APPROVED        | alcohol | REJECTED          | SHARIA_REJECTED | 409         |
      | SB-MUR-2025.0-DRAFT | DRAFT           | car     | BLOCKED           | REQUESTED       | 422         |
