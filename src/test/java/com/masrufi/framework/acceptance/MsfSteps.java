package com.masrufi.framework.acceptance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.masrufi.framework.acceptance.ParameterTypes.MoneyAmount;
import com.masrufi.framework.domain.murabaha.journey.ShariaBoardRuleCatalog;
import com.masrufi.framework.domain.murabaha.journey.ShariaBoardRuleSet;
import io.cucumber.java.After;
import io.cucumber.java.Before;
import io.cucumber.java.Scenario;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import org.opentest4j.TestAbortedException;

/**
 * MSF-J1 Murabaha acceptance step definitions (v1.1 + v1.0 aliases) exercising real FAPI 2.0 JWS/DPoP
 * endpoints, PostgreSQL/Flyway/Redis/Kafka Testcontainers, and CloudEvents headers.
 */
public class MsfSteps {

    private final MsfScenarioState state;
    private final ShariaBoardRuleCatalog ruleCatalog;

    public MsfSteps(MsfScenarioState state, ShariaBoardRuleCatalog ruleCatalog) {
        this.state = Objects.requireNonNull(state);
        this.ruleCatalog = Objects.requireNonNull(ruleCatalog);
    }

    @Before
    public void beforeScenario(Scenario scenario) {
        state.reset(scenario.getName());
        Collection<String> tags = scenario.getSourceTagNames();
        if (tags.contains("@gap")
            || scenario.getName().contains("Mandate revoked mid-journey cancels the case")) {
            throw new TestAbortedException(
                "Deferred @gap scenario (cancellation/repayment/kill-switch endpoints out of scope for MSF-18)"
            );
        }
        boolean hasAdmTag = tags.stream().anyMatch(t -> t.startsWith("@adm-"));
        boolean isActiveAdmG = tags.contains("@adm-g") && tags.contains("@mvp-v0.1");
        if (hasAdmTag && !isActiveAdmG) {
            throw new TestAbortedException(
                "Deferred ADM phase under Wave 1 v0.1 freeze (only @adm-g @mvp-v0.1 active)"
            );
        }
    }

    @After
    public void afterScenario() {
        state.close();
    }

    @Given("{entity} {string} is in state {string}")
    public void entityIsInState(String entityType, String identifier, String targetState) {
        if ("Sharia rule catalogue".equals(entityType)) {
            theShariaBoardRuleCatalogueVersionIs(identifier, targetState);
            return;
        }
        if ("mandate".equals(entityType)) {
            if ("active".equalsIgnoreCase(targetState)) {
                theMandateIsActive(identifier);
            } else if ("revoked".equalsIgnoreCase(targetState)) {
                theMandateIsRevoked(identifier);
            } else {
                throw new AssertionError("Unsupported mandate state: " + targetState);
            }
            return;
        }
        throw new TestAbortedException("Entity state step not applicable to MSF: " + entityType);
    }

    @Given("^the Sharia board rule catalogue version \"([^\"]*)\" is \"([^\"]*)\"$")
    public void theShariaBoardRuleCatalogueVersionIs(String version, String expectedStatus) {
        String resolvedVersion = MurabahaCaseBuilder.resolveRuleVersion(version, expectedStatus);
        if ("APPROVED".equalsIgnoreCase(expectedStatus)) {
            ShariaBoardRuleSet ruleSet = ruleCatalog.findByVersion(resolvedVersion)
                .orElseThrow(() -> new AssertionError("Missing Sharia rule version: " + resolvedVersion));
            assertEquals(ShariaBoardRuleSet.BoardApprovalStatus.APPROVED, ruleSet.boardApprovalStatus());
        }
        state.setActiveRuleVersion(resolvedVersion);
    }

    @Given("mandate {string} lets agent {string} spend up to {money} per transaction and {money} per day")
    public void mandateLetsAgentSpendUpTo(
        String mandateAlias,
        String agentId,
        MoneyAmount perTx,
        MoneyAmount daily
    ) {
        aFamilyMandateWithCaps(mandateAlias, agentId, perTx.amount(), perTx.currency(), daily.amount(), daily.currency());
    }

    @Given("^a family mandate \"([^\"]*)\" for agent \"([^\"]*)\" with per-transaction cap \"([^\"]*)\" (AED|TRY) and daily cap \"([^\"]*)\" (AED|TRY)$")
    public void aFamilyMandateWithCaps(
        String mandateAlias,
        String agentId,
        String perTxCap,
        String perTxCurrency,
        String dailyCap,
        String dailyCurrency
    ) {
        assertEquals(perTxCurrency, dailyCurrency);
        String body = MurabahaCaseBuilder.aMurabahaCase().buildCreateMandateJson(
            agentId,
            MurabahaCaseBuilder.toMinor(perTxCap),
            MurabahaCaseBuilder.toMinor(dailyCap),
            perTxCurrency
        );
        HttpResponse<String> resp = state.post(
            "/api/v1/msf/mandates",
            agentId,
            "MSF_AGENT",
            state.scopedKey("mnd-" + mandateAlias),
            body
        );
        assertEquals(201, resp.statusCode(), resp.body());
        String mandateId = state.getLastResponseJson().path("mandateId").asText();
        state.getMandateAliases().put(mandateAlias, mandateId);
        state.getMandateAgents().put(mandateAlias, agentId);
        state.setCurrentMandateAlias(mandateAlias);
        state.setLastAgentId(agentId);
    }

    @When("the agent {requests} murabaha financing for a {string} costing {money} under mandate {string}")
    public void theAgentRequestsMurabahaFinancingV11(
        String verb,
        String assetName,
        MoneyAmount cost,
        String mandateAlias
    ) {
        theAgentRequestsMurabahaFinancing(assetName, cost.amount(), cost.currency(), mandateAlias);
    }

    @When("^the agent requests murabaha financing for asset \"([^\"]*)\" costing \"([^\"]*)\" (AED|TRY) under mandate \"([^\"]*)\"$")
    public void theAgentRequestsMurabahaFinancing(
        String assetName,
        String costAmount,
        String currency,
        String mandateAlias
    ) {
        String mandateId = state.resolveMandateId(mandateAlias);
        String agentId = state.getMandateAgents().getOrDefault(mandateAlias, "agent-1");
        boolean isIdempotencyScenario = state.getScenarioName().toLowerCase().contains("idempotency");
        long defaultMarkup = isIdempotencyScenario ? 0L : 800_000L;
        String idempotencyKey = isIdempotencyScenario
            ? state.scopedKey("MUR-1")
            : state.scopedKey("req-" + assetName + "-" + System.nanoTime());

        String requestBody = MurabahaCaseBuilder.aMurabahaCase()
            .mandateId(mandateId)
            .asset(assetName)
            .cost(costAmount, currency)
            .markupMinor(defaultMarkup)
            .installments(24)
            .shariaRuleVersion(state.getActiveRuleVersion())
            .buildCreateRequestJson();

        state.setCurrentMandateAlias(mandateAlias);
        state.setLastAgentId(agentId);
        state.setLastRequestPath("/api/v1/msf/murabaha/requests");
        state.setLastRequestBody(requestBody);
        state.setLastRequestIdempotencyKey(idempotencyKey);

        HttpResponse<String> resp = state.post(
            "/api/v1/msf/murabaha/requests",
            agentId,
            "MSF_AGENT",
            idempotencyKey,
            requestBody
        );
        if (resp.statusCode() == 201) {
            state.setCurrentCaseId(state.getLastResponseJson().path("caseId").asText());
        }
    }

    @Given("the request has passed Sharia screening")
    @When("^the request passes Sharia screening$")
    public void theRequestPassesShariaScreening() {
        String mandateId = state.resolveMandateId(state.getCurrentMandateAlias());
        String body = MurabahaCaseBuilder.aMurabahaCase().mandateId(mandateId).buildScreenRequestJson();
        HttpResponse<String> resp = state.post(
            "/api/v1/msf/murabaha/requests/" + state.getCurrentCaseId() + "/screen",
            state.getLastAgentId(),
            "MSF_AGENT",
            state.scopedKey("scr-" + state.getCurrentCaseId()),
            body
        );
        assertEquals(200, resp.statusCode(), resp.body());
        assertEquals("SHARIA_APPROVED", state.getLastResponseJson().path("status").asText());
    }

    @Given("a murabaha contract with a markup of {money} {isPrepared}")
    public void aMurabahaContractWithMarkupIsPreparedV11(MoneyAmount markup, String verb) {
        aMurabahaContractWithMarkupIsPrepared(markup.amount(), markup.currency());
    }

    @When("^a murabaha contract with markup \"([^\"]*)\" (AED|TRY) is prepared$")
    public void aMurabahaContractWithMarkupIsPrepared(String markupAmount, String currency) {
        String mandateId = state.resolveMandateId(state.getCurrentMandateAlias());
        String body = MurabahaCaseBuilder.aMurabahaCase().mandateId(mandateId).buildContractRequestJson();
        HttpResponse<String> resp = state.post(
            "/api/v1/msf/murabaha/requests/" + state.getCurrentCaseId() + "/contract",
            state.getLastAgentId(),
            "MSF_AGENT",
            state.scopedKey("ctr-" + state.getCurrentCaseId()),
            body
        );
        assertEquals(200, resp.statusCode(), resp.body());
        assertEquals("PENDING_HUMAN_SIGNATURE", state.getLastResponseJson().path("status").asText());
        assertEquals(
            MurabahaCaseBuilder.toMinor(markupAmount),
            state.getLastResponseJson().path("markupMinor").asLong()
        );
        assertEquals(currency, state.getLastResponseJson().path("currency").asText());
    }

    @Given("a human signer {signs} the contract")
    public void aHumanSignerSignsTheContractV11(String verb) {
        aHumanSignerSignsTheContract();
    }

    @When("^a human signer signs the contract$")
    public void aHumanSignerSignsTheContract() {
        String body = MurabahaCaseBuilder.aMurabahaCase().buildHumanSignRequestJson(true);
        HttpResponse<String> resp = state.post(
            "/api/v1/msf/murabaha/requests/" + state.getCurrentCaseId() + "/sign",
            "human-signer-01",
            "HUMAN_SIGNER",
            state.scopedKey("sign-" + state.getCurrentCaseId()),
            body
        );
        assertEquals(200, resp.statusCode(), resp.body());
        assertEquals("CONTRACT_SIGNED", state.getLastResponseJson().path("status").asText());
        assertTrue(state.getLastResponseJson().path("humanSignatureRecorded").asBoolean());
    }

    @When("the repayment schedule is generated for {int} months")
    public void theRepaymentScheduleIsGeneratedForMonths(int months) {
        String mandateId = state.resolveMandateId(state.getCurrentMandateAlias());
        String body = MurabahaCaseBuilder.aMurabahaCase().mandateId(mandateId).buildScheduleRequestJson();
        HttpResponse<String> resp = state.post(
            "/api/v1/msf/murabaha/requests/" + state.getCurrentCaseId() + "/schedule",
            state.getLastAgentId(),
            "MSF_AGENT",
            state.scopedKey("sch-" + state.getCurrentCaseId()),
            body
        );
        assertEquals(200, resp.statusCode(), resp.body());
        assertEquals("SCHEDULE_ACTIVE", state.getLastResponseJson().path("status").asText());
        assertEquals(months, state.getLastResponseJson().path("installments").size());
    }

    @Then("the schedule instalments sum to {money}")
    public void theScheduleInstalmentsSumToV11(MoneyAmount expectedTotal) {
        theScheduleInstalmentsSumTo(expectedTotal.amount(), expectedTotal.currency());
    }

    @Then("^the schedule instalments sum to \"([^\"]*)\" (AED|TRY)$")
    public void theScheduleInstalmentsSumTo(String expectedTotal, String currency) {
        JsonNode installments = state.getLastResponseJson().path("installments");
        assertTrue(installments.isArray() && !installments.isEmpty(), "Expected generated installments");
        long sumMinor = 0L;
        for (JsonNode item : installments) {
            assertEquals(currency, item.path("currency").asText());
            sumMinor = Math.addExact(sumMinor, item.path("amountMinor").asLong());
        }
        assertEquals(MurabahaCaseBuilder.toMinor(expectedTotal), sumMinor);
    }

    @Given("a murabaha contract {isPrepared} for case {string}")
    public void aMurabahaContractIsPreparedForCaseV11(String verb, String caseAlias) {
        aMurabahaContractIsPreparedForCase(caseAlias);
    }

    @Given("^a murabaha contract is prepared for case \"([^\"]*)\"$")
    public void aMurabahaContractIsPreparedForCase(String caseAlias) {
        String mandateAlias = state.getCurrentMandateAlias();
        if (mandateAlias == null) {
            aFamilyMandateWithCaps("M-1", "agent-1", "200000.00", "AED", "200000.00", "AED");
            mandateAlias = "M-1";
        }
        theAgentRequestsMurabahaFinancing("car", "100000.00", "AED", mandateAlias);
        assertEquals(201, state.getLastResponse().statusCode(), state.getLastResponse().body());
        theRequestPassesShariaScreening();
        aMurabahaContractWithMarkupIsPrepared("8000.00", "AED");
        state.getCaseAliases().put(caseAlias, state.getCurrentCaseId());
    }

    @When("the agent signs the contract for case {string}")
    public void theAgentSignsTheContractForCase(String caseAlias) {
        String caseId = state.resolveCaseId(caseAlias);
        state.setCurrentCaseId(caseId);
        String body = MurabahaCaseBuilder.aMurabahaCase()
            .humanSignerId(state.getLastAgentId())
            .buildHumanSignRequestJson(true);
        state.post(
            "/api/v1/msf/murabaha/requests/" + caseId + "/sign",
            state.getLastAgentId(),
            "MSF_AGENT",
            state.scopedKey("agent-sign-" + caseAlias),
            body
        );
    }

    @When("the repayment schedule is requested for case {string}")
    public void theRepaymentScheduleIsRequestedForCase(String caseAlias) {
        String caseId = state.resolveCaseId(caseAlias);
        state.setCurrentCaseId(caseId);
        String mandateId = state.resolveMandateId(state.getCurrentMandateAlias());
        String body = MurabahaCaseBuilder.aMurabahaCase().mandateId(mandateId).buildScheduleRequestJson();
        state.post(
            "/api/v1/msf/murabaha/requests/" + caseId + "/schedule",
            state.getLastAgentId(),
            "MSF_AGENT",
            state.scopedKey("pre-sign-sch-" + caseAlias),
            body
        );
    }

    @Then("the screening outcome is {string}")
    public void theScreeningOutcomeIs(String expectedOutcome) {
        assertEquals(201, state.getLastResponse().statusCode(), state.getLastResponse().body());
        String caseId = state.getCurrentCaseId();
        String mandateId = state.resolveMandateId(state.getCurrentMandateAlias());
        String body = MurabahaCaseBuilder.aMurabahaCase().mandateId(mandateId).buildScreenRequestJson();

        HttpResponse<String> screenResp = state.post(
            "/api/v1/msf/murabaha/requests/" + caseId + "/screen",
            state.getLastAgentId(),
            "MSF_AGENT",
            state.scopedKey("scr-fail-" + caseId),
            body
        );
        assertEquals(422, screenResp.statusCode(), screenResp.body());
        assertEquals("sharia_compliance_rejected", state.getLastResponseJson().path("code").asText());

        HttpResponse<String> caseResp = state.get(
            "/api/v1/msf/murabaha/requests/" + caseId,
            state.getLastAgentId(),
            "MSF_AGENT"
        );
        assertEquals(200, caseResp.statusCode(), caseResp.body());
        String actualStatus = state.getLastResponseJson().path("status").asText();
        if ("REJECTED".equalsIgnoreCase(expectedOutcome)) {
            assertEquals("SHARIA_REJECTED", actualStatus);
        } else if ("BLOCKED".equalsIgnoreCase(expectedOutcome)) {
            assertNotEquals("SHARIA_APPROVED", actualStatus);
            assertEquals("REQUESTED", actualStatus);
        } else {
            throw new AssertionError("Unsupported expected screening outcome: " + expectedOutcome);
        }

        List<MsfScenarioState.CapturedKafkaEvent> events = state.pollKafkaEventsForCase(
            caseId,
            matched -> matched.stream().anyMatch(
                e -> "evt.msf.murabaha.audit.v1".equals(e.ceType()) && e.payloadJson().contains("DENIED")
            ),
            Duration.ofSeconds(5)
        );
        assertFalse(events.isEmpty());
        assertTrue(events.stream().anyMatch(e -> "evt.msf.murabaha.audit.v1".equals(e.ceType())
            && e.payloadJson().contains("DENIED")));
    }

    @Given("^the mandate \"([^\"]*)\" is active$")
    public void theMandateIsActive(String mandateAlias) {
        String mandateId = state.resolveMandateId(mandateAlias);
        HttpResponse<String> resp = state.get(
            "/api/v1/msf/mandates/" + mandateId,
            state.getLastAgentId(),
            "MSF_AGENT"
        );
        assertEquals(200, resp.statusCode(), resp.body());
        assertFalse(state.getLastResponseJson().path("revoked").asBoolean());
    }

    @Given("^the mandate \"([^\"]*)\" is revoked$")
    public void theMandateIsRevoked(String mandateAlias) {
        String mandateId = state.resolveMandateId(mandateAlias);
        HttpResponse<String> resp = state.post(
            "/api/v1/msf/mandates/" + mandateId + "/revoke",
            state.getLastAgentId(),
            "MSF_AGENT",
            state.scopedKey("rev-" + mandateAlias),
            "{\"reason\":\"Acceptance test revocation\"}"
        );
        assertEquals(200, resp.statusCode(), resp.body());
        assertTrue(state.getLastResponseJson().path("revoked").asBoolean());
    }

    @When("mandate {string} is revoked before signature")
    @When("^the mandate \"([^\"]*)\" is revoked before signature$")
    public void theMandateIsRevokedBeforeSignature(String mandateAlias) {
        throw new TestAbortedException("GAP: mid-journey case cancellation not yet implemented for " + mandateAlias);
    }

    @Then("{entity} {string} has status {string}")
    public void entityHasStatus(String entityType, String alias, String expectedStatus) {
        if ("case".equals(entityType)) {
            caseHasStatus(alias, expectedStatus);
            return;
        }
        throw new TestAbortedException("Entity status step not applicable: " + entityType);
    }

    public void caseHasStatus(String caseAlias, String expectedStatus) {
        String caseId = state.resolveCaseId(caseAlias);
        HttpResponse<String> resp = state.get(
            "/api/v1/msf/murabaha/requests/" + caseId,
            state.getLastAgentId(),
            "MSF_AGENT"
        );
        assertEquals(200, resp.statusCode(), resp.body());
        assertEquals(expectedStatus, state.getLastResponseJson().path("status").asText());
    }

    @Given("murabaha case {string} has been signed with {int} instalments of {money}")
    public void murabahaCaseSignedWithInstalmentsV11(String caseAlias, int count, MoneyAmount amount) {
        aSignedMurabahaWithInstalments(caseAlias, count, amount.amount(), amount.currency());
    }

    @Given("^a signed murabaha \"([^\"]*)\" with (\\d+) instalments of \"([^\"]*)\" (AED|TRY)$")
    public void aSignedMurabahaWithInstalments(String caseAlias, int count, String amount, String currency) {
        throw new TestAbortedException("GAP: repayment feature deferred for " + caseAlias);
    }

    @Given("instalment {int} of case {string} is {int} days late")
    @Given("^instalment (\\d+) of \"([^\"]*)\" is (\\d+) days late$")
    public void instalmentIsDaysLate(int installmentNumber, String caseAlias, int daysLate) {
        throw new TestAbortedException("GAP: repayment feature deferred for " + caseAlias);
    }

    @When("the customer {pays} instalment {int} of case {string}")
    public void theCustomerPaysInstalmentV11(String verb, int installmentNumber, String caseAlias) {
        theCustomerPaysInstalment(installmentNumber, caseAlias);
    }

    @When("^the customer pays instalment (\\d+) of \"([^\"]*)\"$")
    public void theCustomerPaysInstalment(int installmentNumber, String caseAlias) {
        throw new TestAbortedException("GAP: repayment feature deferred for " + caseAlias);
    }

    @Then("the amount due for instalment {int} is {money}")
    public void theAmountDueForInstalmentIsV11(int installmentNumber, MoneyAmount amount) {
        theAmountDueForInstalmentIs(installmentNumber, amount.amount(), amount.currency());
    }

    @Then("^the amount due for instalment (\\d+) is \"([^\"]*)\" (AED|TRY)$")
    public void theAmountDueForInstalmentIs(int installmentNumber, String amount, String currency) {
        throw new TestAbortedException("GAP: repayment feature deferred");
    }

    @Then("any late charge is recorded as a charity donation, not as income")
    @Then("^any late charge is recorded as a charity donation, not income$")
    public void anyLateChargeIsRecordedAsACharityDonationNotIncome() {
        throw new TestAbortedException("GAP: repayment feature deferred");
    }
}
