# TOGAF ADM: Preliminary (principles: bounded family, human control, per-agent kill switch) and Phase H (backward compatibility).
# Kill switch per agent: business-choreography/agent-journeys-per-family.md observability section.
@mvp @msf @MSF-J1
Feature: MSF ADM guardrails and change rules
  As the Islamic finance business architect
  I want principles and change rules tested as scenarios
  So that agents stay under human control as murabaha evolves

  Background:
    Given the "MSF" acceptance stack is running
    And mandate "M-1" lets agent "agent-1" spend up to 200000.00 AED per transaction and 200000.00 AED per day

  @adm-prelim @p0 @regression @mvp-v0.2 @UC-LN-19
  Scenario: Murabaha journeys stay inside the product family
    When the agent requests murabaha financing for a "car" costing 100000.00 AED under mandate "M-1"
    Then no call leaves the "MSF" product family

  @adm-prelim @p0 @regression @mvp-v0.2 @UC-LN-19 @gap
  Scenario: An engaged kill switch stops the agent from starting murabaha cases
    # GAP: verify a per-agent kill switch exists in MasruFi_Framework PR #3
    Given the kill switch for agent "agent-1" is engaged
    When the agent requests murabaha financing for a "car" costing 100000.00 AED under mandate "M-1"
    Then the request is forbidden
    And no event "evt.msf.murabaha.requested.v1" is emitted

  @adm-h @p1 @regression @mvp-v0.2 @UC-LN-19
  Scenario: The murabaha contract stays backward compatible
    Given contract "docs/contracts/openapi/msf-murabaha-v1.yaml" of repository "MasruFi_Framework" at its last release is the compatibility baseline
    When the candidate contract on the main branch is compared with the baseline
    Then no breaking change is reported
