@UC-MSF-07 @MSF-FS-07 @MSF-F08 @MSF-40
Feature: Murabaha repayment receipt generation with itemized principal and profit allocation
  As a murabaha customer
  I want a repayment receipt with itemized principal and profit allocation breakdown
  So that every instalment payment is transparently accounted for with optimistic locking and atomic outbox emission

  Scenario: Generating a repayment receipt itemizes principal and profit allocation and emits outbox event
    Given a signed Murabaha case with cost price 100000.00 AED, contracted profit 8000.00 AED, and 4 monthly instalments
    And instalment 1 has been paid
    When a repayment receipt is generated for instalment 1
    Then the receipt itemizes principal allocation of 25000.00 AED and profit allocation of 2000.00 AED
    And principal plus profit equals the paid instalment amount of 27000.00 AED with zero interest
    And optimistic locking @Version is enforced on MurabahaCase and PaymentReceipt entities
    And outbox event "evt.msf.murabaha.receipt-generated.v1" is emitted atomically with the receipt breakdown details
