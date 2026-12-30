@MSF-48 @UC-MSF-07 @MSF-FS-07 @MSF-F08 @ba-mvp
Feature: Murabaha contract profit-rate disclosure and Sharia compliance gate
  As the owner operating the MSF delivery stream
  I want Murabaha contract profit-rate disclosure and Sharia compliance gate
  So that Islamic finance framework core domain contracts and compliance workflows

  @p0 @happy
  Scenario: Murabaha contract records cost, markup, and total price immutably before customer acceptance
    Given the MSF service domain follows choreography reference "docs/architecture/README.md"
    When a valid domain request for "MSF-48" is processed
    Then the operation completes atomically and records an auditable outcome

  @p0 @negative
  Scenario: Contract with mutable post-acceptance markup or missing asset ownership fails Sharia compliance validation
    Given a malformed or out-of-policy request for "MSF-48"
    When the MSF domain validates the request
    Then it fails closed with an explicit error and zero state corruption
