package com.masrufi.framework.acceptance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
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
 * Shared acceptance step vocabulary backed by real Testcontainers and Kafka CloudEvents assertions.
 */
public class CommonSteps {

    private final MsfScenarioState state;

    public CommonSteps(MsfScenarioState state) {
        this.state = Objects.requireNonNull(state);
    }

    @Given("the {string} acceptance stack is running in Testcontainers")
    public void theAcceptanceStackIsRunningInTestcontainers(String family) throws Exception {
        assertEquals("MSF", family);
        MsfTestcontainersEnvironment.ensureStarted();
        HttpResponse<String> health = HttpClient.newHttpClient().send(
            HttpRequest.newBuilder(URI.create(state.baseUrl() + "/actuator/health")).GET().build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(200, health.statusCode(), health.body());
        assertTrue(health.body().contains("\"UP\""), "Expected UP health response, got: " + health.body());
    }

    @Then("the response status is {int}")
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

    @Then("events {string} are published in order")
    public void eventsArePublishedInOrder(String csvEventTypes) {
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

    @Then("no event {string} is published")
    public void noEventIsPublished(String eventType) {
        String caseId = state.getCurrentCaseId();
        List<MsfScenarioState.CapturedKafkaEvent> events = state.eventsForCase(caseId);
        boolean foundInKafka = events.stream().anyMatch(e -> eventType.equals(e.ceType()));
        assertFalse(foundInKafka, "Unexpected Kafka event published: " + eventType);

        HttpResponse<String> outboxResp = state.get(
            "/api/v1/msf/murabaha/outbox?caseId=" + caseId,
            state.getLastAgentId(),
            "MSF_AGENT"
        );
        assertEquals(200, outboxResp.statusCode(), outboxResp.body());
        for (JsonNode ev : state.getLastResponseJson().path("events")) {
            assertFalse(eventType.equals(ev.path("ceType").asText()), "Unexpected outbox event: " + eventType);
        }
    }

    @Then("an event {string} is published with CloudEvents headers")
    public void anEventIsPublishedWithCloudEventsHeaders(String eventType) {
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

    @Then("exactly one event {string} is published for key {string}")
    public void exactlyOneEventIsPublishedForKey(String eventType, String key) {
        String resolvedKey = state.resolveCaseId(key);
        List<MsfScenarioState.CapturedKafkaEvent> matches = state.eventsForCase(resolvedKey).stream()
            .filter(e -> eventType.equals(e.ceType()))
            .toList();
        assertEquals(1, matches.size(), "Expected exactly 1 event " + eventType + " for key " + resolvedKey);
        MsfScenarioState.assertCloudEventsHeaders(matches.get(0), null);
    }

    @Then("the event {string} carries {string} = {string}")
    public void theEventCarries(String eventType, String field, String value) {
        String caseId = state.getCurrentCaseId();
        MsfScenarioState.CapturedKafkaEvent match = state.eventsForCase(caseId).stream()
            .filter(e -> eventType.equals(e.ceType()))
            .findFirst()
            .orElseThrow(() -> new AssertionError("Event not found: " + eventType));
        assertTrue(match.payloadJson().contains(value), "Expected " + field + "=" + value + " in " + match.payloadJson());
    }

    @When("the same request is replayed with idempotency key {string}")
    public void theSameRequestIsReplayedWithIdempotencyKey(String idempotencyKey) {
        String scopedKey = state.getLastRequestIdempotencyKey() != null
            ? state.getLastRequestIdempotencyKey()
            : state.scopedKey(idempotencyKey);
        HttpResponse<String> replayResp = state.post(
            state.getLastRequestPath(),
            state.getLastAgentId(),
            "MSF_AGENT",
            scopedKey,
            state.getLastRequestBody()
        );
        assertEquals(201, replayResp.statusCode(), replayResp.body());
    }

    @Then("the replay returns the original result without a second side effect")
    public void theReplayReturnsTheOriginalResultWithoutASecondSideEffect() {
        String replayedCaseId = state.getLastResponseJson().path("caseId").asText();
        assertEquals(state.getCurrentCaseId(), replayedCaseId);
        List<MsfScenarioState.CapturedKafkaEvent> requestedEvents = state.pollKafkaEventsForCase(
            replayedCaseId,
            matched -> matched.stream().anyMatch(e -> "evt.msf.murabaha.requested.v1".equals(e.ceType())),
            Duration.ofSeconds(5)
        ).stream()
            .filter(e -> "evt.msf.murabaha.requested.v1".equals(e.ceType()))
            .toList();
        assertEquals(1, requestedEvents.size(), "Expected exactly 1 requested event after idempotent replay");
    }

    @Given("customer {string} failed KYC")
    public void customerFailedKyc(String customerId) {
        throw new TestAbortedException("Common KYC step not applicable to MSF feature scope: " + customerId);
    }

    @Then("wallet {string} has a balance of {string} {word}")
    public void walletHasBalance(String walletId, String amount, String currency) {
        throw new TestAbortedException("Wallet step not applicable to MSF feature scope: " + walletId);
    }

    @Given("wallet {string} is in state {string}")
    public void walletIsInState(String walletId, String walletState) {
        throw new TestAbortedException("Wallet step not applicable to MSF feature scope: " + walletId);
    }
}
