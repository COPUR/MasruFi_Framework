package com.masrufi.framework.application.murabaha;

import java.time.Instant;
import java.util.regex.Pattern;

/**
 * Immutable CloudEvents 1.0 outbox event record for amanahfi.islamic.events.
 */
public record MurabahaOutboxEvent(
    String ceId,
    String ceType,
    String ceSpecVersion,
    String ceSource,
    Instant ceTime,
    String traceparent,
    String mandateId,
    String topic,
    String partitionKey,
    String payloadJson,
    Instant confirmedAt
) {

    public static final Pattern NON_ZERO_TRACEPARENT = Pattern.compile(
        "^00-(?!0{32})[0-9a-f]{32}-(?!0{16})[0-9a-f]{16}-[0-9a-f]{2}$"
    );

    public MurabahaOutboxEvent {
        requireNonBlank(ceId, "ceId");
        requireNonBlank(ceType, "ceType");
        if (!MurabahaJourneyService.CLOUD_EVENTS_SPEC.equals(ceSpecVersion)) {
            throw new IllegalArgumentException("ceSpecVersion must be 1.0");
        }
        requireNonBlank(ceSource, "ceSource");
        if (ceTime == null) {
            throw new IllegalArgumentException("ceTime must not be null");
        }
        if (traceparent == null || !NON_ZERO_TRACEPARENT.matcher(traceparent).matches()) {
            throw new IllegalArgumentException("traceparent must be a valid non-zero W3C traceparent");
        }
        requireNonBlank(mandateId, "mandateId");
        requireNonBlank(topic, "topic");
        requireNonBlank(partitionKey, "partitionKey");
        requireNonBlank(payloadJson, "payloadJson");
    }

    public MurabahaOutboxEvent withConfirmedAt(Instant confirmed) {
        return new MurabahaOutboxEvent(
            ceId,
            ceType,
            ceSpecVersion,
            ceSource,
            ceTime,
            traceparent,
            mandateId,
            topic,
            partitionKey,
            payloadJson,
            confirmed
        );
    }

    private static void requireNonBlank(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
    }
}
