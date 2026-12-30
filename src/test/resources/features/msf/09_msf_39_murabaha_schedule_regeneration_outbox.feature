@msf @UC-MSF-07 @MSF-GATE
Feature: Murabaha schedule regeneration after partial instalment payment with transactional outbox
  As a murabaha customer
  I want a partial instalment payment to regenerate remaining monthly instalments without altering total contracted profit
  So that the schedule stays Sharia-compliant, concurrency-safe via optimistic locking, and atomically published to the outbox

  @p0 @regression @mvp-v0.5
  Scenario: Partial instalment payment regenerates remaining schedule without altering total contracted profit
    Given a signed Murabaha case with cost price 100000.00 AED, contracted profit 8000.00 AED, and 4 monthly instalments
    When a partial payment of 12000.00 AED is applied to instalment 1
    Then instalment 1 is marked "PARTIALLY_PAID" with paid amount 12000.00 AED
    And the remaining 3 monthly instalments are recalculated to sum to 96000.00 AED
    And the total contracted profit remains unchanged at 8000.00 AED
    And optimistic locking @Version is enforced on MurabahaCase and PaymentSchedule entities
    And outbox event "evt.msf.murabaha.schedule-regenerated.v1" is emitted atomically with the updated schedule state
