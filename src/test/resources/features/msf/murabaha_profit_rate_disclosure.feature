@msf @UC-MSF-07 @MSF-GATE
Feature: Murabaha contract profit-rate disclosure and Sharia compliance gate
  As the owner operating the MSF delivery stream
  I want Murabaha contract profit-rate disclosure and Sharia compliance gate
  So that Islamic finance framework core domain contracts and compliance workflows enforce immutable pre-acceptance disclosure

  @p0 @regression @mvp-v0.5
  Scenario: Murabaha contract records cost, markup, and total price immutably before customer acceptance
    Given the MSF service domain follows choreography reference "docs/architecture/README.md"
    When a valid domain request for "MSF-42" is processed
    Then the operation completes atomically and records an auditable outcome

  @p0 @regression @mvp-v0.5
  Scenario: Contract with missing asset ownership fails Sharia compliance validation
    Given a malformed or out-of-policy request for "MSF-42"
    When the MSF domain validates the request
    Then it fails closed with an explicit error and zero state corruption

  @p0 @regression @mvp-v0.5
  Scenario: Contract with mutable post-acceptance markup fails Sharia compliance validation
    Given a signed Murabaha contract for "MSF-42"
    When a post-acceptance profit-rate disclosure or markup mutation is attempted
    Then it fails closed with an explicit error and zero state corruption
