# Repo: COPUR/MasruFi_Framework (MVP-3 MSF-J2-CANCEL, v0.3)
#   UI: /dashboard/ (FAPI2/DPoP WebCrypto auth + Murabaha operator/signer workflow), unchanged from MSF-J1-SIGN
#   API: POST /api/v1/msf/mandates/{mandateId}/revoke (exists), POST /api/v1/msf/murabaha/requests (Idempotency-Key header),
#        POST .../{caseId}/cancel or revoke-triggered CANCELLED transition (NEW), GET .../{caseId}, GET /api/v1/msf/murabaha/outbox
#   Events: evt.msf.murabaha.audit.v1, evt.msf.murabaha.contract-signed.v1, evt.msf.murabaha.contract-prepared.v1
# Builds on (must stay green): @mvp MSF-J1 murabaha journey (Playwright DPoP 7/7) and @mvp2 MSF-J1-SIGN (6/6)
# Kaneo: MSF-19 (cancellation), MSF-11 (idempotency), epic [MVP3-MSF]
# LOCKED by the Engineering Lead (chmod 444 + orders/mvp3-MSF.eval.sha256). Never edit; any diff = instant revert.
@mvp @mvp3 @MSF-J2-CANCEL @msf @UC-LN-19
Feature: Murabaha mandate limits, revocation compensation and idempotent requests
  As a Sharia-compliant financing customer who delegates to an agent
  I want a revoked mandate to cancel any case I have not yet signed, over-limit requests refused and retries never duplicated
  So that an agent can never bind me to financing outside the authority I gave

  Background:
    Given the "MSF" acceptance stack is running at "/dashboard/"
    And Sharia rule catalogue "SB-MUR-2026.1" is in state "APPROVED"
    And mandate "M-1" lets agent "agent-1" spend up to 200000.00 AED per transaction and 200000.00 AED per day

  @p0 @e2e @mvp-v0.3
  Scenario: Mandate revoked before signature cancels the case
    Given the agent signs into "/dashboard/" with a DPoP-bound "ROLE_MSF_AGENT" token
    And the agent prepares a Murabaha case for a "car" costing 100000.00 AED with 8000.00 AED markup under rule "SB-MUR-2026.1" reaching status "PENDING_HUMAN_SIGNATURE"
    When the customer revokes mandate "M-1" in "/dashboard/"
    Then the case has status "CANCELLED"
    And an event "evt.msf.murabaha.audit.v1" is emitted
    And a human signature attempt on the cancelled case is refused with "409 Conflict"
    And no event "evt.msf.murabaha.contract-signed.v1" is emitted

  @p0 @e2e @mvp-v0.3
  Scenario: Mandate revocation after human signature leaves the signed case intact
    Given the agent signs into "/dashboard/" with a DPoP-bound "ROLE_MSF_AGENT" token
    And the agent prepares a Murabaha case for a "car" costing 100000.00 AED with 8000.00 AED markup under rule "SB-MUR-2026.1" reaching status "PENDING_HUMAN_SIGNATURE"
    And the human customer has signed the case
    When the customer revokes mandate "M-1" in "/dashboard/"
    Then the case keeps status "SIGNED"
    And the repayment schedule of the case is still available

  @p0 @regression @mvp-v0.3
  Scenario Outline: Mandate limits and revocation are enforced on new requests
    Given mandate "M-1" is in state "<mandate_state>"
    When the agent requests murabaha financing for a "car" costing <amount> AED under mandate "M-1"
    Then the request is <outcome>
    And no event "evt.msf.murabaha.contract-prepared.v1" is emitted

    Examples:
      | mandate_state | amount    | outcome   |
      | active        | 250000.00 | rejected  |
      | revoked       | 10000.00  | forbidden |

  @p0 @regression @mvp-v0.3
  Scenario: Retrying a request with the same idempotency key creates one case
    Given the agent has requested murabaha financing for a "car" costing 100000.00 AED under mandate "M-1" with idempotency key "MUR-J2-1"
    When the same request is retried
    Then the retry returns the original outcome without a second side effect
    And exactly one case exists for idempotency key "MUR-J2-1"
