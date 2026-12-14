package com.masrufi.framework.acceptance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.masrufi.framework.acceptance.ParameterTypes.MoneyAmount;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Locked acceptance step definitions for MSF-J2-CANCEL (MVP-3).
 */
public class MsfJ2CancelSteps {

    private final MsfScenarioState state;
    private final JdbcTemplate jdbcTemplate;

    public MsfJ2CancelSteps(MsfScenarioState state, JdbcTemplate jdbcTemplate) {
        this.state = Objects.requireNonNull(state);
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate);
    }

    @When("the customer revokes mandate {string} in {string}")
    public void theCustomerRevokesMandateInDashboard(String mandateAlias, String dashboardPath) {
        String html = fetchDashboardHtml(dashboardPath);
        assertTrue(html.contains("id=\"revokeMandateBtn\""), "Missing revokeMandateBtn in " + dashboardPath);

        String mandateId = state.resolveMandateId(mandateAlias);
        HttpResponse<String> resp = state.post(
            "/api/v1/msf/mandates/" + mandateId + "/revoke",
            "human-signer-01",
            "HUMAN_SIGNER",
            state.scopedKey("cust-rev-" + mandateAlias + "-" + System.nanoTime()),
            "{\"reason\":\"Customer revoked mandate via dashboard\"}"
        );
        assertEquals(200, resp.statusCode(), "Expected customer mandate revoke 200 but got " + resp.body());
        assertTrue(state.getLastResponseJson().path("revoked").asBoolean(), "Expected mandate revoked=true");
        state.setCurrentMandateAlias(mandateAlias);
    }

    @Then("the case has status {string}")
    public void theCaseHasStatus(String expectedStatus) {
        String caseId = state.getCurrentCaseId();
        assertNotNull(caseId, "Missing currentCaseId");
        HttpResponse<String> resp = state.get(
            "/api/v1/msf/murabaha/requests/" + caseId,
            state.getLastAgentId(),
            "MSF_AGENT"
        );
        assertEquals(200, resp.statusCode(), resp.body());
        assertEquals(expectedStatus, state.getLastResponseJson().path("status").asText(), resp.body());
    }

    @Then("a human signature attempt on the cancelled case is refused with {string}")
    public void humanSignatureAttemptOnCancelledCaseIsRefusedWith(String expectedHttpStatus) {
        int expectedCode = Integer.parseInt(expectedHttpStatus.split("\\s+")[0]);
        String caseId = state.getCurrentCaseId();
        String body = MurabahaCaseBuilder.aMurabahaCase().buildHumanSignRequestJson(true);
        HttpResponse<String> resp = state.post(
            "/api/v1/msf/murabaha/requests/" + caseId + "/sign",
            "human-signer-01",
            "HUMAN_SIGNER",
            state.scopedKey("sign-cancelled-" + caseId),
            body
        );
        assertEquals(
            expectedCode,
            resp.statusCode(),
            "Expected HTTP " + expectedCode + " signing cancelled case but got " + resp.body()
        );
    }

    @Given("the human customer has signed the case")
    public void theHumanCustomerHasSignedTheCase() {
        String caseId = state.getCurrentCaseId();
        String body = MurabahaCaseBuilder.aMurabahaCase().buildHumanSignRequestJson(true);
        HttpResponse<String> resp = state.post(
            "/api/v1/msf/murabaha/requests/" + caseId + "/sign",
            "human-signer-01",
            "HUMAN_SIGNER",
            state.scopedKey("human-sign-" + caseId),
            body
        );
        assertEquals(200, resp.statusCode(), resp.body());
        assertEquals("CONTRACT_SIGNED", state.getLastResponseJson().path("status").asText());
        assertTrue(state.getLastResponseJson().path("humanSignatureRecorded").asBoolean());
    }

    @Then("the case keeps status {string}")
    public void theCaseKeepsStatus(String expectedStatus) {
        String caseId = state.getCurrentCaseId();
        HttpResponse<String> resp = state.get(
            "/api/v1/msf/murabaha/requests/" + caseId,
            state.getLastAgentId(),
            "MSF_AGENT"
        );
        assertEquals(200, resp.statusCode(), resp.body());
        String actualStatus = state.getLastResponseJson().path("status").asText();
        assertNotEquals("CANCELLED", actualStatus, "Signed case must not be cancelled");
        if ("SIGNED".equals(expectedStatus)) {
            assertTrue(
                "CONTRACT_SIGNED".equals(actualStatus) || "SCHEDULE_ACTIVE".equals(actualStatus),
                "Expected signed status (CONTRACT_SIGNED/SCHEDULE_ACTIVE) but got " + actualStatus
            );
        } else {
            assertEquals(expectedStatus, actualStatus);
        }
    }

    @Then("the repayment schedule of the case is still available")
    public void theRepaymentScheduleOfTheCaseIsStillAvailable() {
        String caseId = state.getCurrentCaseId();
        HttpResponse<String> getResp = state.get(
            "/api/v1/msf/murabaha/requests/" + caseId,
            state.getLastAgentId(),
            "MSF_AGENT"
        );
        assertEquals(200, getResp.statusCode(), getResp.body());
        JsonNode json = state.getLastResponseJson();
        if (json.path("installments").size() == 0) {
            String mandateId = state.resolveMandateId(state.getCurrentMandateAlias());
            String scheduleBody = MurabahaCaseBuilder.aMurabahaCase().mandateId(mandateId).buildScheduleRequestJson();
            HttpResponse<String> schResp = state.post(
                "/api/v1/msf/murabaha/requests/" + caseId + "/schedule",
                state.getLastAgentId(),
                "MSF_AGENT",
                state.scopedKey("sch-after-revoke-" + caseId),
                scheduleBody
            );
            assertEquals(200, schResp.statusCode(), schResp.body());
            json = state.getLastResponseJson();
        }
        assertEquals("SCHEDULE_ACTIVE", json.path("status").asText());
        JsonNode installments = json.path("installments");
        assertEquals(24, installments.size(), "Expected 24 instalments");
        long sum = 0L;
        for (JsonNode item : installments) {
            sum += item.path("amountMinor").asLong();
        }
        assertEquals(10_800_000L, sum, "Expected 108000.00 AED schedule sum");
    }

    @Given(
        "the agent has requested murabaha financing for a {string} costing {money} under mandate {string}"
            + " with idempotency key {string}"
    )
    public void theAgentHasRequestedMurabahaFinancingWithIdempotencyKey(
        String assetName,
        MoneyAmount cost,
        String mandateAlias,
        String rawIdempotencyKey
    ) {
        String mandateId = state.resolveMandateId(mandateAlias);
        String agentId = state.getMandateAgents().getOrDefault(mandateAlias, "agent-1");
        String scopedKey = state.scopedKey(rawIdempotencyKey);
        String requestBody = MurabahaCaseBuilder.aMurabahaCase()
            .mandateId(mandateId)
            .asset(assetName)
            .cost(cost.amount(), cost.currency())
            .markupMinor(800_000L)
            .installments(24)
            .shariaRuleVersion(state.getActiveRuleVersion())
            .buildCreateRequestJson();

        state.setCurrentMandateAlias(mandateAlias);
        state.setLastAgentId(agentId);
        state.setLastRequestPath("/api/v1/msf/murabaha/requests");
        state.setLastRequestBody(requestBody);
        state.setLastRequestIdempotencyKey(scopedKey);

        HttpResponse<String> resp = state.post(
            "/api/v1/msf/murabaha/requests",
            agentId,
            "MSF_AGENT",
            scopedKey,
            requestBody
        );
        assertEquals(201, resp.statusCode(), resp.body());
        state.setCurrentCaseId(state.getLastResponseJson().path("caseId").asText());
    }

    @Then("exactly one case exists for idempotency key {string}")
    public void exactlyOneCaseExistsForIdempotencyKey(String rawIdempotencyKey) {
        String mandateId = state.resolveMandateId(state.getCurrentMandateAlias());
        String scopedKey = state.getLastRequestIdempotencyKey() != null
            ? state.getLastRequestIdempotencyKey()
            : state.scopedKey(rawIdempotencyKey);

        Integer caseCount = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM msf_murabaha_cases WHERE mandate_id = ?",
            Integer.class,
            mandateId
        );
        assertEquals(1, caseCount, "Expected exactly 1 case row for mandate " + mandateId);

        Integer idemCount = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM msf_idempotency_records WHERE idempotency_key = ?",
            Integer.class,
            scopedKey
        );
        assertEquals(1, idemCount, "Expected exactly 1 idempotency record for key " + scopedKey);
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
