package com.masrufi.framework.acceptance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import org.opentest4j.TestAbortedException;

/**
 * Shared v1.1 + legacy v1.0 acceptance step vocabulary backed by real Testcontainers and Kafka CloudEvents assertions.
 */
public class CommonSteps {

    private final MsfScenarioState state;

    public CommonSteps(MsfScenarioState state) {
        this.state = Objects.requireNonNull(state);
    }

    @Given("the {string} acceptance stack is running")
    @Given("^the \"([^\"]*)\" acceptance stack is running in Testcontainers$")
    public void theAcceptanceStackIsRunning(String family) throws Exception {
        assertEquals("MSF", family);
        MsfTestcontainersEnvironment.ensureStarted();
        HttpResponse<String> health = HttpClient.newHttpClient().send(
            HttpRequest.newBuilder(URI.create(state.baseUrl() + "/actuator/health")).GET().build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(200, health.statusCode(), health.body());
        assertTrue(health.body().contains("\"UP\""), "Expected UP health response, got: " + health.body());
    }

    @Then("the request is {outcome}")
    public void theRequestOutcomeIs(String outcome) {
        int actual = state.getLastResponse().statusCode();
        String body = state.getLastResponse().body();
        switch (outcome) {
            case "accepted" -> assertTrue(actual == 200 || actual == 201 || actual == 202,
                "Expected 2xx accepted but got " + actual + ": " + body);
            case "unauthenticated" -> assertEquals(401, actual, "Expected 401: " + body);
            case "declined" -> assertEquals(402, actual, "Expected 402: " + body);
            case "forbidden" -> assertEquals(403, actual, "Expected 403: " + body);
            case "rejected as a conflict" -> assertEquals(409, actual, "Expected 409: " + body);
            case "rejected" -> assertEquals(422, actual, "Expected 422: " + body);
            default -> throw new AssertionError("Unsupported outcome: " + outcome);
        }
    }

    @Then("^the response status is (-?\\d+)$")
    public void theResponseStatusIs(int expectedStatus) {
        assertEquals(
            expectedStatus,
            state.getLastResponse().statusCode(),
            "Unexpected HTTP body: " + state.getLastResponse().body()
        );
    }

    @Then("the response is a problem detail with type {string}")
    public void theResponseIsAProblemDetailWithType(String expectedType) {
        String contentType = state.getLastResponse().headers().firstValue("Content-Type").orElse("");
        assertTrue(contentType.contains("application/problem+json"), "Expected problem+json, got " + contentType);
        assertEquals(expectedType, state.getLastResponseJson().path("type").asText());
    }

    @Then("events {string} are emitted in that order")
    @Then("^events \"([^\"]*)\" are published in order$")
    public void eventsAreEmittedInOrder(String csvEventTypes) {
        List<String> expectedTypes = Arrays.stream(csvEventTypes.split(","))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .toList();
        String caseId = state.getCurrentCaseId();
        String expectedMandateId = state.resolveMandateId(state.getCurrentMandateAlias());
        List<MsfScenarioState.CapturedKafkaEvent> events = state.pollKafkaEventsForCase(
            caseId,
            matched -> {
                List<String> observed = matched.stream().map(MsfScenarioState.CapturedKafkaEvent::ceType).toList();
                return expectedTypes.stream().allMatch(observed::contains);
            },
            Duration.ofSeconds(5)
        );
        assertFalse(events.isEmpty(), "No Kafka events received for case " + caseId);

        int cursor = 0;
        for (MsfScenarioState.CapturedKafkaEvent event : events) {
            MsfScenarioState.assertCloudEventsHeaders(event, expectedMandateId);
            if (cursor < expectedTypes.size() && expectedTypes.get(cursor).equals(event.ceType())) {
                cursor++;
            }
        }
        assertEquals(
            expectedTypes.size(),
            cursor,
            "Expected ordered Kafka events " + expectedTypes + " but observed "
                + events.stream().map(MsfScenarioState.CapturedKafkaEvent::ceType).toList()
        );
    }

    @Then("{presence} event {string} is emitted")
    public void presenceEventIsEmitted(String presence, String eventType) {
        if ("an".equals(presence)) {
            anEventIsEmitted(eventType);
        } else {
            noEventIsEmitted(eventType);
        }
    }

    @Then("^an event \"([^\"]*)\" is published with CloudEvents headers$")
    public void anEventIsEmitted(String eventType) {
        String caseId = state.getCurrentCaseId();
        String expectedMandateId = state.resolveMandateId(state.getCurrentMandateAlias());
        List<MsfScenarioState.CapturedKafkaEvent> events = state.pollKafkaEventsForCase(
            caseId,
            matched -> matched.stream().anyMatch(e -> eventType.equals(e.ceType())),
            Duration.ofSeconds(5)
        );
        MsfScenarioState.CapturedKafkaEvent match = events.stream()
            .filter(e -> eventType.equals(e.ceType()))
            .findFirst()
            .orElseThrow(() -> new AssertionError("Expected Kafka event " + eventType + " for case " + caseId));
        MsfScenarioState.assertCloudEventsHeaders(match, expectedMandateId);
    }

    @Then("^no event \"([^\"]*)\" is published$")
    public void noEventIsEmitted(String eventType) {
        String caseId = state.getCurrentCaseId();
        String expectedMandateId = state.getCurrentMandateAlias() != null
            ? state.resolveMandateId(state.getCurrentMandateAlias())
            : null;
        List<MsfScenarioState.CapturedKafkaEvent> events = caseId != null
            ? state.eventsForCase(caseId)
            : state.eventsForMandate(expectedMandateId);
        boolean foundInKafka = events.stream().anyMatch(e -> eventType.equals(e.ceType()));
        assertFalse(foundInKafka, "Unexpected Kafka event published: " + eventType);

        String outboxPath = caseId != null
            ? "/api/v1/msf/murabaha/outbox?caseId=" + caseId
            : "/api/v1/msf/murabaha/outbox";
        HttpResponse<String> outboxResp = state.get(
            outboxPath,
            state.getLastAgentId(),
            "MSF_AGENT"
        );
        assertEquals(200, outboxResp.statusCode(), outboxResp.body());
        for (JsonNode ev : state.getLastResponseJson().path("events")) {
            if (caseId == null && expectedMandateId != null
                && !expectedMandateId.equals(ev.path("mandateId").asText())) {
                continue;
            }
            assertFalse(eventType.equals(ev.path("ceType").asText()), "Unexpected outbox event: " + eventType);
        }
    }

    @Then("exactly one event {string} is emitted for {string}")
    @Then("^exactly one event \"([^\"]*)\" is published for key \"([^\"]*)\"$")
    public void exactlyOneEventIsEmittedForKey(String eventType, String key) {
        String resolvedKey = state.resolveCaseId(key);
        List<MsfScenarioState.CapturedKafkaEvent> matches = state.eventsForCase(resolvedKey).stream()
            .filter(e -> eventType.equals(e.ceType()))
            .toList();
        assertEquals(1, matches.size(), "Expected exactly 1 event " + eventType + " for key " + resolvedKey);
        MsfScenarioState.assertCloudEventsHeaders(matches.get(0), null);
    }

    @Then("the emitted event {string} has {string} set to {string}")
    @Then("^the event \"([^\"]*)\" carries \"([^\"]*)\" = \"([^\"]*)\"$")
    public void theEmittedEventHasField(String eventType, String field, String value) {
        String caseId = state.getCurrentCaseId();
        MsfScenarioState.CapturedKafkaEvent match = state.eventsForCase(caseId).stream()
            .filter(e -> eventType.equals(e.ceType()))
            .findFirst()
            .orElseThrow(() -> new AssertionError("Event not found: " + eventType));
        assertTrue(match.payloadJson().contains(value), "Expected " + field + "=" + value + " in " + match.payloadJson());
    }

    @When("the same request is retried")
    public void theSameRequestIsRetried() {
        theSameRequestIsReplayedWithIdempotencyKey("MUR-1");
    }

    @When("^the same request is replayed with idempotency key \"([^\"]*)\"$")
    public void theSameRequestIsReplayedWithIdempotencyKey(String idempotencyKey) {
        String scopedKey = state.getLastRequestIdempotencyKey() != null
            ? state.getLastRequestIdempotencyKey()
            : state.scopedKey(idempotencyKey);
        boolean isPayReplay = state.getLastRequestPath() != null
            && state.getLastRequestPath().contains("/instalments/");
        String actor = isPayReplay ? "human-signer-01" : state.getLastAgentId();
        String role = isPayReplay ? "MSF_CUSTOMER" : "MSF_AGENT";
        HttpResponse<String> replayResp = state.post(
            state.getLastRequestPath(),
            actor,
            role,
            scopedKey,
            state.getLastRequestBody()
        );
        assertEquals(201, replayResp.statusCode(), replayResp.body());
    }

    @Then("the retry returns the original outcome without a second side effect")
    @Then("^the replay returns the original result without a second side effect$")
    public void theRetryReturnsOriginalOutcomeWithoutSecondSideEffect() {
        String replayedCaseId = state.getLastResponseJson().path("caseId").asText();
        assertEquals(state.getCurrentCaseId(), replayedCaseId);
        boolean isPayReplay = state.getLastRequestPath() != null
            && state.getLastRequestPath().contains("/instalments/");
        String expectedEvent = isPayReplay
            ? "evt.msf.murabaha.instalment-paid.v1"
            : "evt.msf.murabaha.requested.v1";
        List<MsfScenarioState.CapturedKafkaEvent> events = state.pollKafkaEventsForCase(
            replayedCaseId,
            matched -> matched.stream().anyMatch(e -> expectedEvent.equals(e.ceType())),
            Duration.ofSeconds(5)
        ).stream()
            .filter(e -> expectedEvent.equals(e.ceType()))
            .toList();
        assertEquals(1, events.size(), "Expected exactly 1 " + expectedEvent + " after idempotent replay");
    }

    @Given("{role} {string} has failed KYC")
    public void roleHasFailedKyc(String roleName, String customerId) {
        throw new TestAbortedException("Common KYC step not applicable to MSF feature scope: " + customerId);
    }

    @Given("^customer \"([^\"]*)\" failed KYC$")
    public void legacyCustomerFailedKyc(String customerId) {
        throw new TestAbortedException("Common KYC step not applicable to MSF feature scope: " + customerId);
    }

    @Then("wallet {string} has a balance of {money}")
    public void walletHasBalanceMoney(String walletId, MoneyAmount amount) {
        throw new TestAbortedException("Wallet step not applicable to MSF feature scope: " + walletId);
    }

    @Then("^wallet \"([^\"]*)\" has a balance of \"([^\"]*)\" (AED|TRY)$")
    public void legacyWalletHasBalance(String walletId, String amount, String currency) {
        throw new TestAbortedException("Wallet step not applicable to MSF feature scope: " + walletId);
    }
}
