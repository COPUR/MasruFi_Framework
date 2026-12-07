# Repo: COPUR/MasruFi_Framework (MVP-4 MSF-J3-REPAY, v0.4)
#   UI: /dashboard/ (FAPI2/DPoP WebCrypto auth + Murabaha customer workflow), unchanged auth path from MSF-J1-SIGN and MSF-J2-CANCEL
#   API: GET /api/v1/msf/murabaha/{caseId}/schedule (exists), POST .../{caseId}/instalments/{n}/pay (Idempotency-Key header, NEW), POST .../{caseId}/settle (NEW; BDAT decides the exact paths)
#   Events: evt.msf.murabaha.instalment-paid.v1, evt.msf.murabaha.case-settled.v1, evt.msf.murabaha.audit.v1
# Builds on (must stay green): @mvp MSF-J1 (Playwright DPoP 7/7), @mvp2 MSF-J1-SIGN (6/6), @mvp3 MSF-J2-CANCEL, regression manifests MVP-2 and MVP-3
# Kaneo: MSF-15, MSF-12 (repayment, was @gap in 02_murabaha_repayment.feature), epic [MVP4-MSF]
# LOCKED by the Engineering Lead (chmod 444 + orders/mvp4-MSF.eval.sha256). Never edit; any diff = instant revert.
@mvp @mvp4 @MSF-J3-REPAY @msf @UC-LN-19
Feature: Murabaha instalment repayment and early settlement without riba
  As a murabaha customer
  I want to pay instalments and settle early without interest or penalty
  So that the financing stays Sharia-compliant through its whole life

  Background:
    Given the "MSF" acceptance stack is running at "/dashboard/"
    And murabaha case "CASE-3" has been signed with 24 instalments of 4500.00 AED

  @p0 @e2e @mvp-v0.4
  Scenario: Customer pays an instalment in the dashboard
    Given the customer signs into "/dashboard/" with a DPoP-bound "ROLE_MSF_CUSTOMER" token
    When the customer pays instalment 1 of case "CASE-3" in "/dashboard/"
    Then instalment 1 of case "CASE-3" has status "PAID"
    And the outstanding balance of case "CASE-3" is 103500.00 AED
    And an event "evt.msf.murabaha.instalment-paid.v1" is emitted

  @p0 @e2e @mvp-v0.4
  Scenario: Late payment does not accrue interest
    Given instalment 3 of case "CASE-3" is 10 days late
    When the customer pays instalment 3 of case "CASE-3"
    Then the amount due for instalment 3 is 4500.00 AED
    And any late charge is recorded as a charity donation, not as income
    And no interest is accrued on case "CASE-3"

  @p0 @regression @mvp-v0.4
  Scenario: Payment for an unsigned case is refused
    Given murabaha case "CASE-9" is prepared and not signed
    When the customer pays instalment 1 of case "CASE-9"
    Then the request is rejected as a conflict
    And no event "evt.msf.murabaha.instalment-paid.v1" is emitted

  @p0 @regression @mvp-v0.4
  Scenario: Retrying a payment with the same idempotency key pays once
    Given the customer has paid instalment 1 of case "CASE-3" with idempotency key "PAY-J3-1"
    When the same request is retried
    Then the retry returns the original outcome without a second side effect
    And exactly one payment exists for idempotency key "PAY-J3-1"

  @p1 @e2e @mvp-v0.4
  Scenario: Early settlement closes the case with no penalty
    Given the customer has paid instalments 1 to 2 of case "CASE-3"
    When the customer settles case "CASE-3" early
    Then case "CASE-3" has status "SETTLED"
    And the settlement amount is 99000.00 AED with no early-settlement penalty
