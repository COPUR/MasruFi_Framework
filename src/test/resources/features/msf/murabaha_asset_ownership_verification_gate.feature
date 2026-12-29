@MSF-43 @UC-MSF-07 @MSF-FS-07 @MSF-F08 @ba-mvp
Feature: Murabaha pre-sale asset ownership verification and Sharia audit log
  As the owner operating the MSF delivery stream
  I want Murabaha pre-sale asset ownership verification and Sharia audit log
  So that Islamic finance framework core domain contracts and compliance workflows

  @p0 @happy
  Scenario: Murabaha sale executes only after institution asset ownership receipt is verified and persisted
    Given the MSF service domain follows choreography reference "docs/architecture/README.md"
    When a valid domain request for "MSF-43" is processed
    Then the operation completes atomically and records an auditable outcome

  @p0 @negative
  Scenario: Sale attempt without verified prior ownership receipt is rejected fail-closed by Sharia compliance gate
    Given a malformed or out-of-policy request for "MSF-43"
    When the MSF domain validates the request
    Then it fails closed with an explicit error and zero state corruption
