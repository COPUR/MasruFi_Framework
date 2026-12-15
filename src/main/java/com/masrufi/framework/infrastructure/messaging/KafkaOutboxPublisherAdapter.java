package com.masrufi.framework.infrastructure.messaging;

import com.masrufi.framework.application.murabaha.MurabahaOutboxEvent;
import com.masrufi.framework.application.murabaha.MurabahaOutboxProperties;
import com.masrufi.framework.application.murabaha.OutboxPublishPort;
import com.masrufi.framework.application.murabaha.ProductFamilyBoundaryGuard;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventSpringDataRepository;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * Transactional JPA + Kafka outbox bridge persisting CloudEvents 1.0 records in PostgreSQL
 * and synchronously publishing them onto amanahfi.islamic.events with CloudEvents headers.
 */
@Component
@Primary
@ConditionalOnProperty(name = "masrufi.outbox.kafka.enabled", havingValue = "true")
public class KafkaOutboxPublisherAdapter implements OutboxPublishPort {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final JpaOutboxPublisherAdapter jpaDelegate;

    @Autowired
    public KafkaOutboxPublisherAdapter(
        KafkaTemplate<String, String> kafkaTemplate,
        OutboxEventSpringDataRepository outboxRepository,
        ObjectProvider<MurabahaOutboxProperties> outboxPropertiesProvider,
        ObjectProvider<ProductFamilyBoundaryGuard> boundaryGuardProvider
    ) {
        this(
            kafkaTemplate,
            outboxRepository,
            outboxPropertiesProvider != null
                ? outboxPropertiesProvider.getIfAvailable(MurabahaOutboxProperties::new)
                : new MurabahaOutboxProperties(),
            boundaryGuardProvider != null
                ? boundaryGuardProvider.getIfAvailable(ProductFamilyBoundaryGuard::new)
                : new ProductFamilyBoundaryGuard()
        );
    }

    public KafkaOutboxPublisherAdapter(
        KafkaTemplate<String, String> kafkaTemplate,
        OutboxEventSpringDataRepository outboxRepository
    ) {
        this(kafkaTemplate, outboxRepository, new MurabahaOutboxProperties(), new ProductFamilyBoundaryGuard());
    }

    public KafkaOutboxPublisherAdapter(
        KafkaTemplate<String, String> kafkaTemplate,
        OutboxEventSpringDataRepository outboxRepository,
        MurabahaOutboxProperties outboxProperties
    ) {
        this(kafkaTemplate, outboxRepository, outboxProperties, new ProductFamilyBoundaryGuard());
    }

    public KafkaOutboxPublisherAdapter(
        KafkaTemplate<String, String> kafkaTemplate,
        OutboxEventSpringDataRepository outboxRepository,
        MurabahaOutboxProperties outboxProperties,
        ProductFamilyBoundaryGuard boundaryGuard
    ) {
        this.kafkaTemplate = Objects.requireNonNull(kafkaTemplate, "kafkaTemplate must not be null");
        this.jpaDelegate = new JpaOutboxPublisherAdapter(
            Objects.requireNonNull(outboxRepository, "outboxRepository must not be null"),
            Objects.requireNonNull(outboxProperties, "outboxProperties must not be null"),
            Objects.requireNonNull(boundaryGuard, "boundaryGuard must not be null")
        );
    }

    @Override
    public PublishConfirmation publish(MurabahaOutboxEvent event) {
        PublishConfirmation persisted = jpaDelegate.publish(event);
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
            return persisted;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted awaiting Kafka outbox publish confirmation", ex);
        } catch (ExecutionException | TimeoutException ex) {
            throw new IllegalStateException("Failed to publish outbox event to Kafka", ex);
        }
    }

    @Override
    public List<MurabahaOutboxEvent> findByCaseId(String caseId) {
        return jpaDelegate.findByCaseId(caseId);
    }

    @Override
    public List<MurabahaOutboxEvent> findAll() {
        return jpaDelegate.findAll();
    }

    @Override
    public List<MurabahaOutboxEvent> findByMandateIds(Collection<String> mandateIds) {
        return jpaDelegate.findByMandateIds(mandateIds);
    }

    private static void addHeader(ProducerRecord<String, String> record, String key, String value) {
        record.headers().add(key, value.getBytes(StandardCharsets.UTF_8));
    }
}
