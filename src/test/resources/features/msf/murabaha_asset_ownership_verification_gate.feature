@msf @UC-MSF-07 @MSF-GATE
Feature: Murabaha pre-sale asset ownership verification and Sharia audit log
  As the owner operating the MSF delivery stream
  I want Murabaha pre-sale asset ownership verification and Sharia audit log
  So that Islamic finance framework core domain contracts and compliance workflows enforce verified institution ownership before sale

  @p0 @regression @mvp-v0.5
  Scenario: Murabaha sale executes only after institution asset ownership receipt is verified and persisted
    Given the MSF service domain follows choreography reference "docs/architecture/README.md"
    When a valid domain request for "MSF-43" is processed
    Then the operation completes atomically and records an auditable outcome

  @p0 @regression @mvp-v0.5
  Scenario: Sale attempt without verified prior ownership receipt is rejected fail-closed by Sharia compliance gate
    Given a malformed or out-of-policy request for "MSF-43"
    When the MSF domain validates the request
    Then it fails closed with an explicit error and zero state corruption

  @p0 @regression @mvp-v0.5
  Scenario: Ownership verification with mismatched supplier fails closed without corrupting case state
    Given a Sharia-approved Murabaha request for "MSF-43" expecting supplier "SUP-MSF43"
    When asset ownership verification is attempted with mismatched supplier "WRONG-SUPPLIER"
    Then it fails closed with an explicit error and zero state corruption
