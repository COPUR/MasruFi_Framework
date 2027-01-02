@msf @UC-MSF-07 @MSF-GATE
Feature: Murabaha contract profit-rate disclosure and Sharia compliance gate: idempotency (follow-up 1)
  As the owner operating the MSF delivery stream
  I want idempotent Murabaha contract profit-rate disclosure and Sharia compliance gate handling
  So that repeated disclosure requests replay atomically without duplicate side effects and policy violations fail closed

  @p0 @regression @mvp-v0.5
  Scenario: The service provides idempotent handling of repeated requests for Murabaha contract profit-rate disclosure and Sharia compliance gate
    Given the MSF service domain follows choreography reference "docs/architecture/README.md"
    When a valid domain request for "MSF-71" is processed
    Then the operation completes atomically and records an auditable outcome

  @p0 @regression @mvp-v0.5
  Scenario: Contract with mutable post-acceptance markup or missing asset ownership fails Sharia compliance validation
    Given a malformed or out-of-policy request for "MSF-71"
    When the MSF domain validates the request
    Then it fails closed with an explicit error and zero state corruption

  @p0 @regression @mvp-v0.5
  Scenario: Reusing an idempotency key for a different Murabaha case fails closed with conflict
    Given a disclosed Murabaha contract for "MSF-71" with a recorded idempotency key
    When the same idempotency key is reused for a different Murabaha case
    Then it fails closed with an idempotency conflict and zero state corruption
