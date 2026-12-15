package com.masrufi.framework.acceptance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.masrufi.framework.acceptance.ParameterTypes.MoneyAmount;
import io.cucumber.java.After;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.opentest4j.TestAbortedException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * TOGAF ADM step definitions: live OpenAPI conformance for @adm-g @mvp-v0.1,
 * plus typed stubs for frozen ADM phases (A/B/C/D/H/Preliminary/AsyncAPI v0.2).
 */
public class AdmSteps {

    private static final Set<String> HTTP_METHODS = Set.of("GET", "POST", "PUT", "PATCH", "DELETE");

    private final RequestMappingHandlerMapping handlerMapping;
    private final MsfScenarioState state;
    private final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory());

    private Set<String> documentedOperations = Set.of();
    private Set<String> exposedOperations = Set.of();
    private List<String> missingSchemaRefs = List.of();
    private String engagedKillSwitchAgent;

    public AdmSteps(
        @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping handlerMapping,
        MsfScenarioState state
    ) {
        this.handlerMapping = Objects.requireNonNull(handlerMapping, "handlerMapping must not be null");
        this.state = Objects.requireNonNull(state, "state must not be null");
    }

    @After
    public void releaseEngagedKillSwitch() {
        if (engagedKillSwitchAgent != null) {
            String agentId = engagedKillSwitchAgent;
            engagedKillSwitchAgent = null;
            state.post(
                "/api/v1/msf/agents/" + agentId + "/kill-switch/release",
                "sharia-auditor-01",
                "SHARIA_AUDITOR",
                state.scopedKey("ks-rel-" + agentId),
                "{\"reason\":\"Scenario cleanup\"}"
            );
        }
    }

    @When("repository {string} is verified against contract {string}")
    public void repositoryIsVerifiedAgainstContract(String repository, String contractRelativePath) throws Exception {
        assertEquals("MasruFi_Framework", repository);
        Path contractPath = Path.of(contractRelativePath);
        assertTrue(Files.exists(contractPath), "Missing OpenAPI contract: " + contractPath);

        JsonNode openApi = yamlMapper.readTree(Files.readString(contractPath));
        assertEquals("3.1.0", openApi.path("openapi").asText());
        assertEquals("https://json-schema.org/draft/2020-12/schema", openApi.path("jsonSchemaDialect").asText());

        JsonNode schemas = openApi.path("components").path("schemas");
        assertFalse(schemas.isMissingNode(), "OpenAPI contract must define components.schemas");

        Set<String> docOps = new LinkedHashSet<>();
        List<String> unresolvedRefs = new ArrayList<>();
        Iterator<Map.Entry<String, JsonNode>> paths = openApi.path("paths").fields();
        while (paths.hasNext()) {
            Map.Entry<String, JsonNode> pathEntry = paths.next();
            String uriPath = pathEntry.getKey();
            Iterator<Map.Entry<String, JsonNode>> methods = pathEntry.getValue().fields();
            while (methods.hasNext()) {
                Map.Entry<String, JsonNode> opEntry = methods.next();
                String method = opEntry.getKey().toUpperCase();
                if (HTTP_METHODS.contains(method)) {
                    docOps.add(method + " " + uriPath);
                    collectUnresolvedSchemaRefs(opEntry.getValue(), schemas, unresolvedRefs);
                }
            }
        }

        Set<String> springOps = new LinkedHashSet<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : handlerMapping.getHandlerMethods().entrySet()) {
            Set<String> patterns = entry.getKey().getPatternValues();
            Set<RequestMethod> methods = entry.getKey().getMethodsCondition().getMethods();
            for (String pattern : patterns) {
                if (!pattern.startsWith("/api/v1/msf")) {
                    continue;
                }
                for (RequestMethod method : methods) {
                    springOps.add(method.name() + " " + pattern);
                }
            }
        }

        this.documentedOperations = Set.copyOf(docOps);
        this.exposedOperations = Set.copyOf(springOps);
        this.missingSchemaRefs = List.copyOf(unresolvedRefs);
    }

    @Then("every documented operation conforms to the contract")
    public void everyDocumentedOperationConformsToTheContract() {
        assertFalse(documentedOperations.isEmpty(), "No documented operations found in OpenAPI contract");
        assertTrue(missingSchemaRefs.isEmpty(), "Unresolved OpenAPI schema refs: " + missingSchemaRefs);
        List<String> missingInController = documentedOperations.stream()
            .filter(op -> !exposedOperations.contains(op))
            .toList();
        assertTrue(missingInController.isEmpty(), "Documented OpenAPI operations missing in controller: " + missingInController);
    }

    @Then("no undocumented operation is exposed")
    public void noUndocumentedOperationIsExposed() {
        List<String> undocumented = exposedOperations.stream()
            .filter(op -> !documentedOperations.contains(op))
            .toList();
        assertTrue(undocumented.isEmpty(), "Undocumented /api/v1/msf operations exposed: " + undocumented);
    }

    @When("the markup of case {string} is changed to {money}")
    public void markupOfCaseIsChanged(String caseRef, MoneyAmount markup) {
        String caseId = state.resolveCaseId(caseRef);
        state.setCurrentCaseId(caseId);
        long newMarkupMinor = MurabahaCaseBuilder.toMinor(markup.amount());
        String body = "{\"markupMinor\":" + newMarkupMinor
            + ",\"currency\":\"" + markup.currency()
            + "\",\"reason\":\"ADM-B post-signature price immutability check\"}";
        state.patch(
            "/api/v1/msf/murabaha/requests/" + caseId + "/markup",
            state.getLastAgentId(),
            "MSF_AGENT",
            state.scopedKey("amend-markup-" + caseRef + "-" + newMarkupMinor),
            body
        );
    }

    @Given("the request for case {string} has passed Sharia screening without recorded asset ownership")
    public void requestPassedScreeningWithoutOwnership(String caseRef) {
        throw new TestAbortedException("Deferred under Wave 1 v0.1 ADM freeze");
    }

    @When("the murabaha contract is prepared for case {string}")
    public void murabahaContractPreparedForCase(String caseRef) {
        throw new TestAbortedException("Deferred under Wave 1 v0.1 ADM freeze");
    }

    @Then("the screening decision records rule catalogue version {string}")
    public void screeningDecisionRecordsCatalogueVersion(String version) {
        throw new TestAbortedException("Deferred under Wave 1 v0.1 ADM freeze");
    }

    @Then("every emitted event carries the CloudEvents attributes {string}")
    public void everyEmittedEventCarriesCloudEventsAttributes(String attributes) {
        throw new TestAbortedException("Deferred under Wave 1 v0.1 ADM freeze");
    }

    @Then("the trace of the journey carries the attributes {string}")
    public void traceCarriesAttributes(String attributes) {
        throw new TestAbortedException("Deferred under Wave 1 v0.1 ADM freeze");
    }

    @Then("no secret value appears in logs, events or responses")
    public void noSecretValueAppearsInLogsEventsOrResponses() {
        throw new TestAbortedException("Deferred under Wave 1 v0.1 ADM freeze");
    }

    @When("the events emitted in the journey are validated against event contract {string} of repository {string}")
    public void eventsValidatedAgainstEventContract(String contract, String repo) {
        throw new TestAbortedException("Deferred under Wave 1 v0.1 ADM freeze");
    }

    @Then("every emitted event conforms to its schema")
    public void everyEmittedEventConformsToItsSchema() {
        throw new TestAbortedException("Deferred under Wave 1 v0.1 ADM freeze");
    }

    @Then("no call leaves the {string} product family")
    public void noCallLeavesProductFamily(String family) {
        throw new TestAbortedException("Deferred under Wave 1 v0.1 ADM freeze");
    }

    @Given("the kill switch for agent {string} is engaged")
    public void killSwitchForAgentIsEngaged(String agentRef) {
        HttpResponse<String> resp = state.post(
            "/api/v1/msf/agents/" + agentRef + "/kill-switch/engage",
            "sharia-auditor-01",
            "SHARIA_AUDITOR",
            state.scopedKey("ks-eng-" + agentRef),
            "{\"reason\":\"ADM preliminary guardrail test\"}"
        );
        assertEquals(200, resp.statusCode(), resp.body());
        assertTrue(state.getLastResponseJson().path("engaged").asBoolean(), resp.body());
        this.engagedKillSwitchAgent = agentRef;
    }

    @Given("contract {string} of repository {string} at its last release is the compatibility baseline")
    public void contractAtLastReleaseIsBaseline(String contract, String repo) {
        throw new TestAbortedException("Deferred under Wave 1 v0.1 ADM freeze");
    }

    @When("the candidate contract on the main branch is compared with the baseline")
    public void candidateContractComparedWithBaseline() {
        throw new TestAbortedException("Deferred under Wave 1 v0.1 ADM freeze");
    }

    @Then("no breaking change is reported")
    public void noBreakingChangeIsReported() {
        throw new TestAbortedException("Deferred under Wave 1 v0.1 ADM freeze");
    }

    private static void collectUnresolvedSchemaRefs(JsonNode node, JsonNode schemas, List<String> unresolved) {
        if (node == null || node.isMissingNode()) {
            return;
        }
        if (node.isObject()) {
            JsonNode ref = node.get("$ref");
            if (ref != null && ref.isTextual()) {
                String refText = ref.asText();
                String prefix = "#/components/schemas/";
                if (refText.startsWith(prefix)) {
                    String schemaName = refText.substring(prefix.length());
                    if (schemas.path(schemaName).isMissingNode()) {
                        unresolved.add(refText);
                    }
                }
            }
            node.fields().forEachRemaining(e -> collectUnresolvedSchemaRefs(e.getValue(), schemas, unresolved));
        } else if (node.isArray()) {
            node.forEach(item -> collectUnresolvedSchemaRefs(item, schemas, unresolved));
        }
    }
}
