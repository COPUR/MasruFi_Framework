package com.masrufi.framework.application.murabaha;

import java.time.Instant;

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
}
