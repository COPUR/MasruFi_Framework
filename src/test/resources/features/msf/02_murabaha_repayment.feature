# GAP (COVERED by 06_msf_j3_repay.feature): murabaha instalment payment and early settlement endpoints + dashboard UI are covered by
#   06_msf_j3_repay.feature (MSF-25 [MVP4-MSF] / MSF-15 / MSF-12); @gap retained here so MVP-1..3 baseline behavior stays unchanged.
# Steps v1.1 (STEP-CHANGES-v1.1.md)
@mvp @msf @MSF-J1 @UC-LN-19
Feature: Murabaha instalment repayment without riba
  As a murabaha customer
  I want to pay instalments and settle early without interest-based penalties
  So that the financing stays Sharia-compliant through its life

  Background:
    Given the "MSF" acceptance stack is running
    And murabaha case "CASE-3" has been signed with 24 instalments of 4500.00 AED

  @p1 @e2e @mvp-v0.3
  Scenario: Late payment does not accrue interest
    # COVERED by 06_msf_j3_repay.feature (MSF-25 / MSF-15 / MSF-12)
    Given instalment 3 of case "CASE-3" is 10 days late
    When the customer pays instalment 3 of case "CASE-3"
    Then the amount due for instalment 3 is 4500.00 AED
    And any late charge is recorded as a charity donation, not as income

  @p1 @regression @mvp-v0.3
  Scenario: Payment for an unsigned case is refused
    # COVERED by 06_msf_j3_repay.feature (MSF-25 / MSF-15 / MSF-12)
    Given murabaha case "CASE-9" is prepared and not signed
    When the customer pays instalment 1 of case "CASE-9"
    Then the request is rejected as a conflict
    And no event "evt.msf.murabaha.instalment-paid.v1" is emitted
