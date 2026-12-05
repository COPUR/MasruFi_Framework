@mvp @msf @MSF-J2 @UC-LN-20
Feature: Banking payment allocation waterfall and regulatory compliance
  As a borrower or loan officer
  I want payments allocated strictly across fees, interest, and principal with TILA, RESPA, and FDCPA safeguards
  So that partial payments, late fees, and regulatory protections are enforced consistently

  Background:
    Given the "MSF" acceptance stack is running
    And a loan of 1000.00 USD exists for borrower "borrower-1"

  @p0 @e2e @mvp-v0.2
  Scenario: Payment allocates across fees, interest, and principal in strict waterfall order
    When "borrower-1" submits a waterfall payment of 300.00 USD with 40.00 fees, 60.00 interest, and 1000.00 principal
    Then the waterfall allocates 40.00 USD to fees, 60.00 USD to interest, and 200.00 USD to principal
    And the remaining total balance is 800.00 USD
    And TILA, RESPA, and FDCPA compliance flags are all true

  @p0 @regression @mvp-v0.2
  Scenario: Partial payment and RESPA 60-day transfer safe harbor protect borrower from late fees
    When "borrower-1" submits a partial waterfall payment of 80.00 USD at 25 days past due within 30 days of servicing transfer
    Then the assessed late fee is 0.00 USD under RESPA safe harbor
    And the waterfall allocates 0.00 USD to fees, 50.00 USD to interest, and 30.00 USD to principal
    And the payment is marked as a partial payment with 970.00 USD principal remaining
