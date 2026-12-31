@msf @UC-MSF-41 @MSF-GATE
Feature: Sharia-compliant financial product orchestration across MasruFi contracts

  @p0 @regression @mvp-v0.5
  Scenario: Initiate, screen, book, and settle a Sharia-compliant Islamic financing orchestration
    Given an approved Sharia board rule version "SB-MUR-2026.1" and an active MSF mandate
    When an MSF agent initiates a Sharia-compliant "IJARAH" product orchestration for "EQUIPMENT" with principal 250000 and profit 15000 "AED"
    And the orchestration is booked and then settled with unique idempotency keys
    Then the orchestration transitions through SCREENED_COMPLIANT, BOOKED, and SETTLED with CloudEvents outbox trails

  @p0 @regression @mvp-v0.5
  Scenario: Invalid or Sharia-non-compliant orchestration input fails closed without partial state
    Given an approved Sharia board rule version "SB-MUR-2026.1" and an active MSF mandate
    When an MSF agent initiates a "QARD_HASSAN" orchestration with non-zero profit 5000 "AED" or prohibited asset "GAMBLING" or draft rule "SB-MUR-2025.0-DRAFT"
    Then the orchestration is rejected with a Sharia compliance error, zero orchestration rows are stored, and a durable DENIED audit record is persisted

  @p0 @regression @mvp-v0.5
  Scenario: Idempotent replay and compensating reversal avoid duplicate records and events
    Given an approved Sharia board rule version "SB-MUR-2026.1" and an active MSF mandate
    When the same orchestration initiation and subsequent reversal run twice with identical idempotency keys
    Then the same orchestration identifier and REVERSED state are returned without duplicate records or outbox events
