@msf @UC-MSF-07 @MSF-GATE
Feature: Murabaha pre-sale asset ownership verification and Sharia audit log: idempotency (follow-up 2)
  As the owner operating the MSF delivery stream
  I want idempotent handling of Murabaha pre-sale asset ownership verification and Sharia audit log requests
  So that repeated verification requests replay atomically without duplicate side effects and policy violations fail closed

  @p0 @regression @mvp-v0.5
  Scenario: The service provides idempotent handling of repeated requests for Murabaha pre-sale asset ownership verification and Sharia audit log
    Given the MSF service domain follows choreography reference "docs/architecture/README.md"
    When a valid domain request for "MSF-72" is processed
    Then the operation completes atomically and records an auditable outcome

  @p0 @regression @mvp-v0.5
  Scenario: Sale attempt without verified prior ownership receipt is rejected fail-closed by Sharia compliance gate
    Given a malformed or out-of-policy request for "MSF-72"
    When the MSF domain validates the request
    Then it fails closed with an explicit error and zero state corruption

  @p0 @regression @mvp-v0.5
  Scenario: Reusing an idempotency key with different asset ownership verification payload fails closed with conflict
    Given a verified Murabaha asset ownership receipt for "MSF-72" with a recorded idempotency key
    When the same idempotency key is reused with a different ownership evidence payload
    Then it fails closed with an idempotency conflict and zero state corruption
