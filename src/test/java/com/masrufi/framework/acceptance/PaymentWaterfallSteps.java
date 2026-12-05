package com.masrufi.framework.acceptance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.util.Objects;

/**
 * Acceptance step definitions for MSF-9 / SEC-T38 banking payment allocation waterfall.
 */
public class PaymentWaterfallSteps {

    private final MsfScenarioState state;

    public PaymentWaterfallSteps(MsfScenarioState state) {
        this.state = Objects.requireNonNull(state);
    }

    @Given("a loan of {bigdecimal} USD exists for borrower {string}")
    public void aLoanExistsForBorrower(BigDecimal principalAmount, String borrowerId) {
        String body = """
            {
              "lenderId": "lender-1",
              "borrowerId": "%s",
              "asset": {
                "type": "EQUITY",
                "ticker": "HLAL",
                "quantity": 10.00
              },
              "principalAmount": %s,
              "currency": "USD",
              "repaymentDate": "%s",
              "purpose": "Waterfall acceptance test loan"
            }
            """.formatted(borrowerId, principalAmount.toPlainString(), LocalDate.now().plusMonths(6));

        HttpResponse<String> resp = state.postWithXIdempotencyKey(
            "/api/v1/loans",
            "loan-officer-1",
            "LOAN_OFFICER",
            state.scopedKey("wf-loan-" + borrowerId),
            body
        );
        assertEquals(201, resp.statusCode(), resp.body());
        String loanId = state.getLastResponseJson().path("loanId").asText();
        state.setCurrentCaseId(loanId);
    }

    @When("loan officer {string} submits a Sharia waterfall payment for {string} of {bigdecimal} USD with {bigdecimal} fees and {bigdecimal} principal")
    public void officerSubmitsShariaWaterfallPayment(
        String officerId,
        String borrowerId,
        BigDecimal paymentAmount,
        BigDecimal feesDue,
        BigDecimal principalDue
    ) {
        String loanId = state.getCurrentCaseId();
        String today = LocalDate.now().toString();
        String body = """
            {
              "payerId": "%s",
              "paymentAmount": %s,
              "currency": "USD",
              "existingFeesDue": %s,
              "accruedInterestDue": 0.00,
              "principalDue": %s,
              "overdueInstallmentAmount": 0.00,
              "daysPastDue": 0,
              "accountMode": "SHARIA_ZERO_RIBA",
              "feeAuthorizedByAgreement": true,
              "activeValidationDispute": false,
              "paymentReceivedDate": "%s",
              "creditedDate": "%s",
              "paymentReference": "WF-ACC-001"
            }
            """.formatted(
            borrowerId,
            paymentAmount.toPlainString(),
            feesDue.toPlainString(),
            principalDue.toPlainString(),
            today,
            today
        );

        HttpResponse<String> resp = state.postWithXIdempotencyKey(
            "/api/v1/loans/" + loanId + "/payments/waterfall",
            officerId,
            "LOAN_OFFICER",
            state.scopedKey("wf-pay-" + loanId),
            body
        );
        assertEquals(200, resp.statusCode(), resp.body());
    }

    @When("loan officer {string} submits a partial Sharia waterfall payment for {string} of {bigdecimal} USD at {int} days past due within {int} days of servicing transfer")
    public void officerSubmitsPartialShariaWaterfallWithRespaSafeHarbor(
        String officerId,
        String borrowerId,
        BigDecimal paymentAmount,
        int daysPastDue,
        int transferDaysElapsed
    ) {
        String loanId = state.getCurrentCaseId();
        String today = LocalDate.now().toString();
        String body = """
            {
              "payerId": "%s",
              "paymentAmount": %s,
              "currency": "USD",
              "existingFeesDue": 0.00,
              "accruedInterestDue": 0.00,
              "principalDue": 1000.00,
              "overdueInstallmentAmount": 250.00,
              "daysPastDue": %d,
              "accountMode": "SHARIA_ZERO_RIBA",
              "feeAuthorizedByAgreement": true,
              "activeValidationDispute": false,
              "servicingTransferDaysElapsed": %d,
              "paymentReceivedDate": "%s",
              "creditedDate": "%s",
              "paymentReference": "WF-RESPA-001"
            }
            """.formatted(
            borrowerId,
            paymentAmount.toPlainString(),
            daysPastDue,
            transferDaysElapsed,
            today,
            today
        );

        HttpResponse<String> resp = state.postWithXIdempotencyKey(
            "/api/v1/loans/" + loanId + "/payments/waterfall",
            officerId,
            "LOAN_OFFICER",
            state.scopedKey("wf-respa-" + loanId),
            body
        );
        assertEquals(200, resp.statusCode(), resp.body());
    }

    @When("borrower {string} attempts to submit a servicing waterfall payment directly")
    public void borrowerAttemptsServicingWaterfallPaymentDirectly(String borrowerId) {
        String loanId = state.getCurrentCaseId();
        String today = LocalDate.now().toString();
        String body = """
            {
              "payerId": "%s",
              "paymentAmount": 100.00,
              "currency": "USD",
              "existingFeesDue": 0.00,
              "accruedInterestDue": 0.00,
              "principalDue": 1000.00,
              "overdueInstallmentAmount": 0.00,
              "daysPastDue": 0,
              "accountMode": "SHARIA_ZERO_RIBA",
              "feeAuthorizedByAgreement": true,
              "activeValidationDispute": false,
              "paymentReceivedDate": "%s",
              "creditedDate": "%s",
              "paymentReference": "WF-BORROWER-ATTEMPT"
            }
            """.formatted(borrowerId, today, today);

        state.postWithXIdempotencyKey(
            "/api/v1/loans/" + loanId + "/payments/waterfall",
            borrowerId,
            "BORROWER",
            state.scopedKey("wf-borrower-attempt-" + loanId),
            body
        );
    }

    @Then("the servicing waterfall request is rejected with status {int}")
    public void servicingWaterfallRequestIsRejectedWithStatus(int expectedStatus) {
        assertEquals(expectedStatus, state.getLastResponse().statusCode(), state.getLastResponse().body());
    }

    @When("loan officer {string} submits a Sharia waterfall payment for {string} of {bigdecimal} USD at {int} days past due on {bigdecimal} overdue installment")
    public void officerSubmitsShariaWaterfallWithLateCharity(
        String officerId,
        String borrowerId,
        BigDecimal paymentAmount,
        int daysPastDue,
        BigDecimal overdueInstallment
    ) {
        String loanId = state.getCurrentCaseId();
        String today = LocalDate.now().toString();
        String body = """
            {
              "payerId": "%s",
              "paymentAmount": %s,
              "currency": "USD",
              "existingFeesDue": 0.00,
              "accruedInterestDue": 0.00,
              "principalDue": 1000.00,
              "overdueInstallmentAmount": %s,
              "daysPastDue": %d,
              "accountMode": "SHARIA_ZERO_RIBA",
              "feeAuthorizedByAgreement": true,
              "activeValidationDispute": false,
              "paymentReceivedDate": "%s",
              "creditedDate": "%s",
              "paymentReference": "WF-CHARITY-001"
            }
            """.formatted(
            borrowerId,
            paymentAmount.toPlainString(),
            overdueInstallment.toPlainString(),
            daysPastDue,
            today,
            today
        );

        HttpResponse<String> resp = state.postWithXIdempotencyKey(
            "/api/v1/loans/" + loanId + "/payments/waterfall",
            officerId,
            "LOAN_OFFICER",
            state.scopedKey("wf-charity-" + loanId),
            body
        );
        assertEquals(200, resp.statusCode(), resp.body());
    }

    @Then("the persisted loan remaining balance is {bigdecimal} USD")
    public void thePersistedLoanRemainingBalanceIs(BigDecimal expectedRemaining) {
        String loanId = state.getCurrentCaseId();
        HttpResponse<String> resp = state.get("/api/v1/loans/" + loanId, "loan-officer-1", "LOAN_OFFICER");
        assertEquals(200, resp.statusCode(), resp.body());
        assertDecimalEquals(expectedRemaining, state.getLastResponseJson().path("remainingBalance").path("amount"));
    }

    @Then("the waterfall segregates {bigdecimal} USD to charity separately from {bigdecimal} USD servicer fees")
    public void theWaterfallSegregatesCharitySeparatelyFromServicerFees(
        BigDecimal expectedCharity,
        BigDecimal expectedServicerFees
    ) {
        JsonNode json = state.getLastResponseJson();
        assertDecimalEquals(expectedCharity, json.path("charityAmountRouted").path("amount"));
        assertDecimalEquals(expectedServicerFees, json.path("feesApplied").path("amount"));
        assertTrue(json.path("lateFeeAssessment").path("charityRouted").asBoolean());
    }

    @Then("the waterfall allocates {bigdecimal} USD to fees, {bigdecimal} USD to interest, and {bigdecimal} USD to principal")
    public void theWaterfallAllocates(BigDecimal fees, BigDecimal interest, BigDecimal principal) {
        JsonNode json = state.getLastResponseJson();
        assertDecimalEquals(fees, json.path("feesApplied").path("amount"));
        assertDecimalEquals(interest, json.path("interestApplied").path("amount"));
        assertDecimalEquals(principal, json.path("principalApplied").path("amount"));
    }

    @Then("the remaining total balance is {bigdecimal} USD")
    public void theRemainingTotalBalanceIs(BigDecimal expectedTotal) {
        assertDecimalEquals(expectedTotal, state.getLastResponseJson().path("totalRemainingBalance").path("amount"));
    }

    @Then("TILA, RESPA, and FDCPA compliance flags are all true")
    public void complianceFlagsAreAllTrue() {
        JsonNode compliance = state.getLastResponseJson().path("compliance");
        assertTrue(compliance.path("tilaCompliant").asBoolean());
        assertTrue(compliance.path("respaCompliant").asBoolean());
        assertTrue(compliance.path("fdcpaCompliant").asBoolean());
    }

    @Then("the assessed late fee is {bigdecimal} USD under RESPA safe harbor")
    public void theAssessedLateFeeIsUnderRespaSafeHarbor(BigDecimal expectedFee) {
        JsonNode lateFee = state.getLastResponseJson().path("lateFeeAssessment");
        assertDecimalEquals(expectedFee, lateFee.path("assessedLateFee").path("amount"));
        assertTrue(lateFee.path("respaTransferSafeHarborApplied").asBoolean());
    }

    @Then("the payment is marked as a partial payment with {bigdecimal} USD principal remaining")
    public void paymentIsMarkedAsPartialWithPrincipalRemaining(BigDecimal expectedPrincipalRemaining) {
        JsonNode json = state.getLastResponseJson();
        assertTrue(json.path("partialPayment").asBoolean());
        assertEquals("PARTIAL_APPLIED_WATERFALL", json.path("partialPaymentDisposition").asText());
        assertDecimalEquals(expectedPrincipalRemaining, json.path("remainingPrincipalDue").path("amount"));
    }

    private static void assertDecimalEquals(BigDecimal expected, JsonNode actualNode) {
        assertEquals(0, expected.compareTo(new BigDecimal(actualNode.asText())),
            "Expected " + expected + " but got " + actualNode.asText());
    }
}
