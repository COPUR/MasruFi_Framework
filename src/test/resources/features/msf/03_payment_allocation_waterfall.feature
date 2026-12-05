@mvp @msf @MSF-J2 @UC-LN-20
Feature: Banking payment allocation waterfall and regulatory compliance
  As a loan officer servicing Qard Hassan loans
  I want payments allocated strictly across fees, charity commitments, and principal with TILA, RESPA, FDCPA, and AAOIFI safeguards
  So that partial payments, late commitments, and regulatory protections are enforced consistently

  Background:
    Given the "MSF" acceptance stack is running
    And a loan of 1000.00 USD exists for borrower "borrower-1"

  @p0 @e2e @mvp-v0.2
  Scenario: Servicer allocates Qard Hassan payment in strict Sharia waterfall order and updates loan balance
    When loan officer "loan-officer-1" submits a Sharia waterfall payment for "borrower-1" of 300.00 USD with 40.00 fees and 1000.00 principal
    Then the waterfall allocates 40.00 USD to fees, 0.00 USD to interest, and 260.00 USD to principal
    And the remaining total balance is 740.00 USD
    And TILA, RESPA, and FDCPA compliance flags are all true
    And the persisted loan remaining balance is 740.00 USD

  @p0 @regression @mvp-v0.2
  Scenario: Partial payment and RESPA 60-day transfer safe harbor protect borrower from late fees
    When loan officer "loan-officer-1" submits a partial Sharia waterfall payment for "borrower-1" of 80.00 USD at 25 days past due within 30 days of servicing transfer
    Then the assessed late fee is 0.00 USD under RESPA safe harbor
    And the waterfall allocates 0.00 USD to fees, 0.00 USD to interest, and 80.00 USD to principal
    And the payment is marked as a partial payment with 920.00 USD principal remaining

  @p0 @regression @mvp-v0.2
  Scenario: Borrower self-attestation is forbidden and Sharia charity commitment is segregated from servicer fees
    When borrower "borrower-1" attempts to submit a servicing waterfall payment directly
    Then the servicing waterfall request is rejected with status 403
    When loan officer "loan-officer-1" submits a Sharia waterfall payment for "borrower-1" of 200.00 USD at 20 days past due on 500.00 overdue installment
    Then the waterfall segregates 25.00 USD to charity separately from 0.00 USD servicer fees
    And the waterfall allocates 0.00 USD to fees, 0.00 USD to interest, and 175.00 USD to principal
