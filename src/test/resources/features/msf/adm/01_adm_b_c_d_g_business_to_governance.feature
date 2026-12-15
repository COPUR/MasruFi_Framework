# TOGAF ADM iteration 1: Phases B, C, D and G for the murabaha MVP.
# Repo: COPUR/MasruFi_Framework PR #3 (not merged): docs/contracts/openapi/msf-murabaha-v1.yaml, docs/contracts/asyncapi/msf-murabaha-events-v1.yaml
# Topics: evt.msf.murabaha.*.v1 on channel amanahfi.islamic.events
@mvp @msf @MSF-J1
Feature: MSF ADM rules, data, technology and contract compliance for murabaha
  As the Islamic finance product owner
  I want Sharia business rules, event data, NFRs and contract compliance tested
  So that murabaha ships Sharia-compliant, auditable and true to its contracts

  Background:
    Given the "MSF" acceptance stack is running
    And Sharia rule catalogue "2026.1" is in state "APPROVED"
    And mandate "M-1" lets agent "agent-1" spend up to 200000.00 AED per transaction and 200000.00 AED per day

  @adm-b @price-lock @p0 @regression @mvp-v0.2 @UC-LN-19
  Scenario: The murabaha price cannot change after signature
    # Sharia rule: the sale price (cost plus markup) is fixed once agreed
    Given a murabaha contract has been prepared for case "CASE-5"
    And a human signer has signed the contract
    When the markup of case "CASE-5" is changed to 9000.00 AED
    Then the request is rejected as a conflict

  @adm-b @p0 @regression @mvp-v0.2 @UC-LN-19 @gap
  Scenario: The financier must own the asset before the murabaha contract is prepared
    # GAP: asset ownership step not found in msf-murabaha-v1.yaml (PR #3); confirm with the Sharia domain expert
    Given the request for case "CASE-6" has passed Sharia screening without recorded asset ownership
    When the murabaha contract is prepared for case "CASE-6"
    Then the request is rejected as a conflict

  @adm-a @p1 @regression @mvp-v0.2 @UC-LN-19
  Scenario: Every screening decision records the rule catalogue version
    # Stakeholder concern: Sharia board governance
    When the agent requests murabaha financing for a "car" costing 100000.00 AED under mandate "M-1"
    Then the screening decision records rule catalogue version "2026.1"

  @adm-c @p0 @regression @mvp-v0.2 @UC-LN-19
  Scenario: Murabaha events use the CloudEvents envelope with the mandate id
    When the agent requests murabaha financing for a "car" costing 100000.00 AED under mandate "M-1"
    Then every emitted event carries the CloudEvents attributes "ce_id,ce_type,traceparent,mandateid"

  @adm-d @p1 @regression @mvp-v0.2 @UC-LN-19
  Scenario: The murabaha journey is traceable and leaks no secrets
    When the agent requests murabaha financing for a "car" costing 100000.00 AED under mandate "M-1"
    Then the trace of the journey carries the attributes "agent.id,mandate.id"
    And no secret value appears in logs, events or responses

  @adm-g @p1 @regression @mvp-v0.1 @UC-LN-19
  Scenario: The murabaha service conforms to its OpenAPI contract
    # Runs once PR #3 is on main
    When repository "MasruFi_Framework" is verified against contract "docs/contracts/openapi/msf-murabaha-v1.yaml"
    Then every documented operation conforms to the contract
    And no undocumented operation is exposed

  @adm-g @p1 @regression @mvp-v0.2 @UC-LN-19
  Scenario: Murabaha events conform to their AsyncAPI contract
    Given the agent has requested murabaha financing for a "car" costing 100000.00 AED under mandate "M-1"
    When the events emitted in the journey are validated against event contract "docs/contracts/asyncapi/msf-murabaha-events-v1.yaml" of repository "MasruFi_Framework"
    Then every emitted event conforms to its schema
