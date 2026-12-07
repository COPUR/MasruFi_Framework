package com.masrufi.framework.acceptance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.masrufi.framework.acceptance.ParameterTypes.MoneyAmount;
import io.cucumber.java.Before;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Locked acceptance step definitions for MSF-J3-REPAY (MVP-4).
 */
public class MsfJ3RepaySteps {

    private static final String CUSTOMER_SUBJECT = "human-signer-01";
    private static final String CUSTOMER_ROLE = "MSF_CUSTOMER";

    private final MsfScenarioState state;
    private final JdbcTemplate jdbcTemplate;
    private final Map<String, Integer> lateDaysByKey = new HashMap<>();
    private HttpResponse<String> lastPayResponse;
    private JsonNode lastPayJson;
    private HttpResponse<String> lastSettleResponse;
    private JsonNode lastSettleJson;
    private int lastPaidInstallmentNumber;
    private String lastPaidCaseId;

    public MsfJ3RepaySteps(MsfScenarioState state, JdbcTemplate jdbcTemplate) {
        this.state = Objects.requireNonNull(state);
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate);
    }

    @Before
    public void resetRepayState() {
        this.lateDaysByKey.clear();
        this.lastPayResponse = null;
        this.lastPayJson = null;
        this.lastSettleResponse = null;
        this.lastSettleJson = null;
        this.lastPaidInstallmentNumber = 0;
        this.lastPaidCaseId = null;
    }

    @Given("murabaha case {string} has been signed with {int} instalments of {money}")
    public void murabahaCaseSignedWithInstalmentsV11(String caseAlias, int count, MoneyAmount amount) {
        aSignedMurabahaWithInstalments(caseAlias, count, amount.amount(), amount.currency());
    }

    @Given("^a signed murabaha \"([^\"]*)\" with (\\d+) instalments of \"([^\"]*)\" (AED|TRY)$")
    public void aSignedMurabahaWithInstalments(String caseAlias, int count, String amount, String currency) {
        String agentId = "agent-1";
        String mandateId = ensureMandate(caseAlias, agentId, currency);
        long installmentMinor = MurabahaCaseBuilder.toMinor(amount);
        long totalSaleMinor = Math.multiplyExact(installmentMinor, count);
        long costMinor = 10_000_000L;
        long markupMinor = totalSaleMinor - costMinor;
        assertTrue(markupMinor >= 0L, "Expected total sale >= cost");

        String caseId = prepareCaseToStatus(
            caseAlias,
            mandateId,
            agentId,
            "VEHICLE",
            "car",
            costMinor,
            markupMinor,
            currency,
            count,
            "SB-MUR-2026.1"
        );

        String signBody = MurabahaCaseBuilder.aMurabahaCase().buildHumanSignRequestJson(true);
        HttpResponse<String> signResp = state.post(
            "/api/v1/msf/murabaha/requests/" + caseId + "/sign",
            CUSTOMER_SUBJECT,
            "HUMAN_SIGNER",
            state.scopedKey("repay-sign-" + caseAlias),
            signBody
        );
        assertEquals(200, signResp.statusCode(), signResp.body());
        assertEquals("CONTRACT_SIGNED", state.getLastResponseJson().path("status").asText());

        String schedBody = MurabahaCaseBuilder.aMurabahaCase().mandateId(mandateId).buildScheduleRequestJson();
        HttpResponse<String> schedResp = state.post(
            "/api/v1/msf/murabaha/requests/" + caseId + "/schedule",
            agentId,
            "MSF_AGENT",
            state.scopedKey("repay-sched-" + caseAlias),
            schedBody
        );
        assertEquals(200, schedResp.statusCode(), schedResp.body());
        assertEquals("SCHEDULE_ACTIVE", state.getLastResponseJson().path("status").asText());
        assertEquals(count, state.getLastResponseJson().path("installments").size());
    }

    @Given("the customer signs into {string} with a DPoP-bound {string} token")
    public void customerSignsIntoDashboardWithDpopToken(String dashboardPath, String role) {
        String html = fetchDashboardHtml(dashboardPath);
        assertTrue(html.contains("id=\"payInstalmentBtn\""), "Missing payInstalmentBtn in " + dashboardPath);
        assertTrue(html.contains("id=\"settleEarlyBtn\""), "Missing settleEarlyBtn in " + dashboardPath);
        assertTrue(
            html.contains("id=\"outstandingBalanceValue\""),
            "Missing outstandingBalanceValue in " + dashboardPath
        );
        String normalizedRole = role.startsWith("ROLE_") ? role.substring(5) : role;
        assertEquals(CUSTOMER_ROLE, normalizedRole);
        String caseId = state.getCurrentCaseId();
        assertNotNull(caseId, "Missing currentCaseId");
        HttpResponse<String> getResp = state.get(
            "/api/v1/msf/murabaha/requests/" + caseId,
            CUSTOMER_SUBJECT,
            normalizedRole
        );
        assertEquals(200, getResp.statusCode(), getResp.body());
    }

    @When("the customer pays instalment {int} of case {string} in {string}")
    public void customerPaysInstalmentInDashboard(int installmentNumber, String caseAlias, String dashboardPath) {
        String html = fetchDashboardHtml(dashboardPath);
        assertTrue(html.contains("id=\"payInstalmentBtn\""), "Missing payInstalmentBtn in " + dashboardPath);
        HttpResponse<String> resp = submitPay(caseAlias, installmentNumber, state.scopedKey("ui-pay-" + caseAlias + "-" + installmentNumber));
        assertEquals(201, resp.statusCode(), "Expected HTTP 201 on customer pay but got " + resp.body());
    }

    @Then("instalment {int} of case {string} has status {string}")
    public void instalmentHasStatus(int installmentNumber, String caseAlias, String expectedStatus) {
        String caseId = state.resolveCaseId(caseAlias);
        HttpResponse<String> resp = state.get(
            "/api/v1/msf/murabaha/requests/" + caseId,
            CUSTOMER_SUBJECT,
            CUSTOMER_ROLE
        );
        assertEquals(200, resp.statusCode(), resp.body());
        JsonNode found = null;
        for (JsonNode item : state.getLastResponseJson().path("installments")) {
            if (item.path("installmentNumber").asInt() == installmentNumber) {
                found = item;
                break;
            }
        }
        assertNotNull(found, "Missing installment " + installmentNumber + " for case " + caseId);
        assertEquals(expectedStatus, found.path("status").asText(), found.toPrettyString());
    }

    @Then("the outstanding balance of case {string} is {money}")
    public void outstandingBalanceOfCaseIs(String caseAlias, MoneyAmount expectedBalance) {
        String caseId = state.resolveCaseId(caseAlias);
        HttpResponse<String> resp = state.get(
            "/api/v1/msf/murabaha/requests/" + caseId,
            CUSTOMER_SUBJECT,
            CUSTOMER_ROLE
        );
        assertEquals(200, resp.statusCode(), resp.body());
        long expectedMinor = MurabahaCaseBuilder.toMinor(expectedBalance.amount());
        assertEquals(
            expectedMinor,
            state.getLastResponseJson().path("outstandingBalanceMinor").asLong(-1L),
            resp.body()
        );
    }

    @Given("instalment {int} of case {string} is {int} days late")
    @Given("^instalment (\\d+) of \"([^\"]*)\" is (\\d+) days late$")
    public void instalmentIsDaysLate(int installmentNumber, String caseAlias, int daysLate) {
        lateDaysByKey.put(caseAlias + "#" + installmentNumber, daysLate);
    }

    @When("the customer {pays} instalment {int} of case {string}")
    public void theCustomerPaysInstalmentV11(String verb, int installmentNumber, String caseAlias) {
        theCustomerPaysInstalment(installmentNumber, caseAlias);
    }

    @When("^the customer pays instalment (\\d+) of \"([^\"]*)\"$")
    public void theCustomerPaysInstalment(int installmentNumber, String caseAlias) {
        submitPay(
            caseAlias,
            installmentNumber,
            state.scopedKey("pay-" + caseAlias + "-" + installmentNumber + "-" + System.nanoTime())
        );
    }

    @Then("the amount due for instalment {int} is {money}")
    public void theAmountDueForInstalmentIsV11(int installmentNumber, MoneyAmount amount) {
        theAmountDueForInstalmentIs(installmentNumber, amount.amount(), amount.currency());
    }

    @Then("^the amount due for instalment (\\d+) is \"([^\"]*)\" (AED|TRY)$")
    public void theAmountDueForInstalmentIs(int installmentNumber, String amount, String currency) {
        assertNotNull(lastPayResponse, "Missing payment response");
        assertEquals(201, lastPayResponse.statusCode(), lastPayResponse.body());
        assertEquals(installmentNumber, lastPaidInstallmentNumber);
        long expectedMinor = MurabahaCaseBuilder.toMinor(amount);
        assertEquals(expectedMinor, lastPayJson.path("amountDueMinor").asLong(-1L), lastPayResponse.body());
        assertEquals(0L, lastPayJson.path("interestAccruedMinor").asLong(-1L), lastPayResponse.body());
        assertEquals(currency, lastPayJson.path("currency").asText());
    }

    @Then("any late charge is recorded as a charity donation, not as income")
    @Then("^any late charge is recorded as a charity donation, not income$")
    public void anyLateChargeIsRecordedAsACharityDonationNotIncome() {
        assertNotNull(lastPayResponse, "Missing payment response");
        assertEquals(201, lastPayResponse.statusCode(), lastPayResponse.body());
        long charityMinor = lastPayJson.path("charityDonationMinor").asLong(0L);
        long servicerIncomeMinor = lastPayJson.path("servicerIncomeMinor").asLong(-1L);
        assertTrue(charityMinor > 0L, "Expected charityDonationMinor > 0 for late payment: " + lastPayResponse.body());
        assertEquals(0L, servicerIncomeMinor, "Servicer income from late charge must be 0: " + lastPayResponse.body());
        Integer rows = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM msf_charity_donations WHERE case_id = ?",
            Integer.class,
            lastPaidCaseId
        );
        assertNotNull(rows);
        assertTrue(rows >= 1, "Expected persisted row in msf_charity_donations for case " + lastPaidCaseId);
    }

    @Then("no interest is accrued on case {string}")
    public void noInterestIsAccruedOnCase(String caseAlias) {
        String caseId = state.resolveCaseId(caseAlias);
        HttpResponse<String> resp = state.get(
            "/api/v1/msf/murabaha/requests/" + caseId,
            CUSTOMER_SUBJECT,
            CUSTOMER_ROLE
        );
        assertEquals(200, resp.statusCode(), resp.body());
        assertEquals(0L, state.getLastResponseJson().path("accruedInterestMinor").asLong(-1L), resp.body());
        assertEquals(10_800_000L, state.getLastResponseJson().path("totalSaleMinor").asLong(-1L), resp.body());
    }

    @Given("murabaha case {string} is prepared and not signed")
    public void murabahaCaseIsPreparedAndNotSigned(String caseAlias) {
        String agentId = "agent-1";
        String mandateId = ensureMandate(caseAlias, agentId, "AED");
        prepareCaseToStatus(
            caseAlias,
            mandateId,
            agentId,
            "VEHICLE",
            "car",
            10_000_000L,
            800_000L,
            "AED",
            24,
            "SB-MUR-2026.1"
        );
        HttpResponse<String> resp = state.get(
            "/api/v1/msf/murabaha/requests/" + state.resolveCaseId(caseAlias),
            agentId,
            "MSF_AGENT"
        );
        assertEquals(200, resp.statusCode(), resp.body());
        assertEquals("PENDING_HUMAN_SIGNATURE", state.getLastResponseJson().path("status").asText());
    }

    @Given("the customer has paid instalment {int} of case {string} with idempotency key {string}")
    public void customerHasPaidInstalmentWithIdempotencyKey(
        int installmentNumber,
        String caseAlias,
        String rawIdempotencyKey
    ) {
        String scopedKey = state.scopedKey(rawIdempotencyKey);
        HttpResponse<String> resp = submitPay(caseAlias, installmentNumber, scopedKey);
        assertEquals(201, resp.statusCode(), resp.body());
    }

    @Then("exactly one payment exists for idempotency key {string}")
    public void exactlyOnePaymentExistsForIdempotencyKey(String rawIdempotencyKey) {
        String scopedKey = state.getLastRequestIdempotencyKey() != null
            ? state.getLastRequestIdempotencyKey()
            : state.scopedKey(rawIdempotencyKey);

        Integer payCount = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM msf_murabaha_payments WHERE case_id = ? AND installment_number = ?",
            Integer.class,
            lastPaidCaseId,
            lastPaidInstallmentNumber
        );
        assertEquals(1, payCount, "Expected exactly 1 payment row for case " + lastPaidCaseId);

        Integer idemCount = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM msf_idempotency_records WHERE idempotency_key = ?",
            Integer.class,
            scopedKey
        );
        assertEquals(1, idemCount, "Expected exactly 1 idempotency record for key " + scopedKey);

        HttpResponse<String> resp = state.get(
            "/api/v1/msf/murabaha/requests/" + lastPaidCaseId,
            CUSTOMER_SUBJECT,
            CUSTOMER_ROLE
        );
        assertEquals(200, resp.statusCode(), resp.body());
        assertEquals(10_350_000L, state.getLastResponseJson().path("outstandingBalanceMinor").asLong(-1L));
    }

    @Given("the customer has paid instalments {int} to {int} of case {string}")
    public void customerHasPaidInstalmentsRange(int fromInstallment, int toInstallment, String caseAlias) {
        assertTrue(fromInstallment >= 1 && toInstallment >= fromInstallment);
        for (int n = fromInstallment; n <= toInstallment; n++) {
            HttpResponse<String> resp = submitPay(caseAlias, n, state.scopedKey("range-pay-" + caseAlias + "-" + n));
            assertEquals(201, resp.statusCode(), resp.body());
        }
    }

    @When("the customer settles case {string} early")
    public void customerSettlesCaseEarly(String caseAlias) {
        String caseId = state.resolveCaseId(caseAlias);
        String body = "{\"ruleVersion\":\"SB-MUR-2026.1\"}";
        String path = "/api/v1/msf/murabaha/requests/" + caseId + "/settle";
        String idemKey = state.scopedKey("settle-" + caseAlias);
        this.lastSettleResponse = state.post(path, CUSTOMER_SUBJECT, CUSTOMER_ROLE, idemKey, body);
        this.lastSettleJson = state.getLastResponseJson();
        assertEquals(200, lastSettleResponse.statusCode(), lastSettleResponse.body());
    }

    @Then("the settlement amount is {money} with no early-settlement penalty")
    public void settlementAmountIsWithNoPenalty(MoneyAmount expectedSettlement) {
        assertNotNull(lastSettleResponse, "Missing settlement response");
        long expectedMinor = MurabahaCaseBuilder.toMinor(expectedSettlement.amount());
        assertEquals(
            expectedMinor,
            lastSettleJson.path("settlementAmountMinor").asLong(-1L),
            lastSettleResponse.body()
        );
        assertEquals(
            0L,
            lastSettleJson.path("earlySettlementPenaltyMinor").asLong(-1L),
            lastSettleResponse.body()
        );
        assertEquals(
            0L,
            lastSettleJson.path("outstandingBalanceMinor").asLong(-1L),
            lastSettleResponse.body()
        );
        String caseId = state.getCurrentCaseId();
        List<MsfScenarioState.CapturedKafkaEvent> events = state.pollKafkaEventsForCase(
            caseId,
            matched -> matched.stream().anyMatch(e -> "evt.msf.murabaha.case-settled.v1".equals(e.ceType())),
            Duration.ofSeconds(5)
        );
        assertTrue(
            events.stream().anyMatch(e -> "evt.msf.murabaha.case-settled.v1".equals(e.ceType())),
            "Expected evt.msf.murabaha.case-settled.v1 for case " + caseId
        );
    }

    private String ensureMandate(String mandateAlias, String agentId, String currency) {
        if (state.getMandateAliases().containsKey(mandateAlias)) {
            return state.getMandateAliases().get(mandateAlias);
        }
        String body = MurabahaCaseBuilder.aMurabahaCase().buildCreateMandateJson(
            agentId,
            20_000_000L,
            40_000_000L,
            currency
        );
        HttpResponse<String> resp = state.post(
            "/api/v1/msf/mandates",
            agentId,
            "MSF_AGENT",
            state.scopedKey("repay-mnd-" + mandateAlias),
            body
        );
        assertEquals(201, resp.statusCode(), resp.body());
        String mandateId = state.getLastResponseJson().path("mandateId").asText();
        state.getMandateAliases().put(mandateAlias, mandateId);
        state.getMandateAgents().put(mandateAlias, agentId);
        state.setCurrentMandateAlias(mandateAlias);
        state.setLastAgentId(agentId);
        return mandateId;
    }

    private String prepareCaseToStatus(
        String caseAlias,
        String mandateId,
        String agentId,
        String assetCategory,
        String assetName,
        long costMinor,
        long markupMinor,
        String currency,
        int installments,
        String ruleVersion
    ) {
        state.setActiveRuleVersion(ruleVersion);
        String reqBody = MurabahaCaseBuilder.aMurabahaCase()
            .mandateId(mandateId)
            .asset(assetName)
            .cost(String.format("%d.%02d", costMinor / 100, costMinor % 100), currency)
            .markupMinor(markupMinor)
            .installments(installments)
            .shariaRuleVersion(ruleVersion)
            .buildCreateRequestJson();
        HttpResponse<String> reqResp = state.post(
            "/api/v1/msf/murabaha/requests",
            agentId,
            "MSF_AGENT",
            state.scopedKey("repay-req-" + caseAlias),
            reqBody
        );
        assertEquals(201, reqResp.statusCode(), reqResp.body());
        String caseId = state.getLastResponseJson().path("caseId").asText();
        state.getCaseAliases().put(caseAlias, caseId);
        state.setCurrentCaseId(caseId);

        String screenBody = MurabahaCaseBuilder.aMurabahaCase().mandateId(mandateId).buildScreenRequestJson();
        HttpResponse<String> screenResp = state.post(
            "/api/v1/msf/murabaha/requests/" + caseId + "/screen",
            agentId,
            "MSF_AGENT",
            state.scopedKey("repay-scr-" + caseAlias),
            screenBody
        );
        assertEquals(200, screenResp.statusCode(), screenResp.body());

        String contractBody = MurabahaCaseBuilder.aMurabahaCase().mandateId(mandateId).buildContractRequestJson();
        HttpResponse<String> contractResp = state.post(
            "/api/v1/msf/murabaha/requests/" + caseId + "/contract",
            agentId,
            "MSF_AGENT",
            state.scopedKey("repay-ctr-" + caseAlias),
            contractBody
        );
        assertEquals(200, contractResp.statusCode(), contractResp.body());
        return caseId;
    }

    private HttpResponse<String> submitPay(String caseAlias, int installmentNumber, String idempotencyKey) {
        String caseId = state.resolveCaseId(caseAlias);
        state.setCurrentCaseId(caseId);
        int daysLate = lateDaysByKey.getOrDefault(caseAlias + "#" + installmentNumber, 0);
        String path = "/api/v1/msf/murabaha/requests/" + caseId + "/instalments/" + installmentNumber + "/pay";
        String body = "{\"daysLate\":" + daysLate + "}";
        state.setLastRequestPath(path);
        state.setLastRequestBody(body);
        state.setLastRequestIdempotencyKey(idempotencyKey);
        this.lastPaidCaseId = caseId;
        this.lastPaidInstallmentNumber = installmentNumber;
        this.lastPayResponse = state.post(path, CUSTOMER_SUBJECT, CUSTOMER_ROLE, idempotencyKey, body);
        this.lastPayJson = state.getLastResponseJson();
        return this.lastPayResponse;
    }

    private String fetchDashboardHtml(String dashboardPath) {
        try {
            HttpResponse<String> page = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create(state.baseUrl() + dashboardPath)).GET().build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, page.statusCode(), "Dashboard GET failed for " + dashboardPath);
            return page.body();
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to fetch dashboard at " + dashboardPath, ex);
        }
    }
}
