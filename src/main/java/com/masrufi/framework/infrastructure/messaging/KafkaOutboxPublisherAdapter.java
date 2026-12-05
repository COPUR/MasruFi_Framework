package com.masrufi.framework.infrastructure.messaging;

import com.masrufi.framework.application.murabaha.MurabahaOutboxEvent;
import com.masrufi.framework.application.murabaha.OutboxPublishPort;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * Kafka outbox publisher emitting CloudEvents 1.0 headers onto amanahfi.islamic.events
 * and awaiting synchronous broker acknowledgment.
 */
@Component
@ConditionalOnProperty(name = "masrufi.outbox.kafka.enabled", havingValue = "true")
public class KafkaOutboxPublisherAdapter implements OutboxPublishPort {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final List<MurabahaOutboxEvent> published = new CopyOnWriteArrayList<>();

    public KafkaOutboxPublisherAdapter(KafkaTemplate<String, String> kafkaTemplate) {
        this.kafkaTemplate = Objects.requireNonNull(kafkaTemplate, "kafkaTemplate must not be null");
    }

    @Override
    public PublishConfirmation publish(MurabahaOutboxEvent event) {
        ProducerRecord<String, String> record = new ProducerRecord<>(
            event.topic(),
            event.partitionKey(),
            event.payloadJson()
        );
        addHeader(record, "ce_id", event.ceId());
        addHeader(record, "ce_type", event.ceType());
        addHeader(record, "ce_specversion", event.ceSpecVersion());
        addHeader(record, "ce_source", event.ceSource());
        addHeader(record, "ce_time", event.ceTime().toString());
        addHeader(record, "traceparent", event.traceparent());
        addHeader(record, "mandateid", event.mandateId());

        try {
            kafkaTemplate.send(record).get(5, TimeUnit.SECONDS);
            Instant confirmedAt = Instant.now();
            published.add(event.withConfirmedAt(confirmedAt));
            return new PublishConfirmation(event.ceId(), confirmedAt);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted awaiting Kafka outbox publish confirmation", ex);
        } catch (ExecutionException | TimeoutException ex) {
            throw new IllegalStateException("Failed to publish outbox event to Kafka", ex);
        }
    }

    @Override
    public List<MurabahaOutboxEvent> findByCaseId(String caseId) {
        return published.stream()
            .filter(event -> caseId.equals(event.partitionKey()))
            .toList();
    }

    @Override
    public List<MurabahaOutboxEvent> findAll() {
        return List.copyOf(published);
    }

    private static void addHeader(ProducerRecord<String, String> record, String key, String value) {
        record.headers().add(key, value.getBytes(StandardCharsets.UTF_8));
    }
}
