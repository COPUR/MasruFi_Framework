@msf @UC-MSF-07 @MSF-GATE
Feature: Murabaha contract profit-rate disclosure and Sharia compliance gate: audit trail (follow-up 3)
  As the owner operating the MSF delivery stream
  I want auditable state transitions for Murabaha contract profit-rate disclosure and Sharia compliance gate
  So that every allowed disclosure and denied Sharia compliance violation produces a durable, redacted audit trail

  @p0 @regression @mvp-v0.5
  Scenario: The service provides auditable state transitions for Murabaha contract profit-rate disclosure and Sharia compliance gate
    Given the MSF service domain follows choreography reference "docs/architecture/README.md"
    When a valid domain request for "MSF-73" is processed
    Then the operation completes atomically and records an auditable outcome

  @p0 @regression @mvp-v0.5
  Scenario: Contract with mutable post-acceptance markup or missing asset ownership fails Sharia compliance validation
    Given a malformed or out-of-policy request for "MSF-73"
    When the MSF domain validates the request
    Then it fails closed with an explicit error and zero state corruption

  @p0 @regression @mvp-v0.5
  Scenario: Denied post-acceptance profit-rate disclosure preserves a durable Sharia audit trail with zero state corruption
    Given a signed Murabaha contract for "MSF-73"
    When a post-acceptance profit-rate disclosure is attempted for "MSF-73"
    Then it fails closed with an explicit error and records a durable denied audit entry
