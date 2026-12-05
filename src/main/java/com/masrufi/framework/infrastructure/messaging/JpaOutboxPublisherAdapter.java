package com.masrufi.framework.infrastructure.messaging;

import com.masrufi.framework.application.murabaha.MurabahaOutboxEvent;
import com.masrufi.framework.application.murabaha.OutboxPublishPort;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventSpringDataRepository;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * Transactional JPA outbox publisher persisting CloudEvents 1.0 records in the active ACID unit of work.
 */
@Component
@Primary
@ConditionalOnProperty(name = "masrufi.outbox.kafka.enabled", havingValue = "false", matchIfMissing = true)
public class JpaOutboxPublisherAdapter implements OutboxPublishPort {

    private final OutboxEventSpringDataRepository repository;

    public JpaOutboxPublisherAdapter(OutboxEventSpringDataRepository repository) {
        this.repository = repository;
    }

    @Override
    public PublishConfirmation publish(MurabahaOutboxEvent event) {
        Instant confirmedAt = Instant.now();
        OutboxEventJpaEntity saved = repository.saveAndFlush(new OutboxEventJpaEntity(
            event.ceId(),
            event.ceType(),
            event.ceSpecVersion(),
            event.ceSource(),
            event.ceTime(),
            event.traceparent(),
            event.mandateId(),
            event.topic(),
            event.partitionKey(),
            event.payloadJson(),
            confirmedAt,
            true
        ));
        return new PublishConfirmation(saved.getCeId(), saved.getConfirmedAt());
    }

    @Override
    public List<MurabahaOutboxEvent> findByCaseId(String caseId) {
        return repository.findByPartitionKeyOrderByCeTimeAsc(caseId).stream()
            .map(JpaOutboxPublisherAdapter::toEvent)
            .toList();
    }

    @Override
    public List<MurabahaOutboxEvent> findAll() {
        return repository.findAllByOrderByCeTimeAsc().stream()
            .map(JpaOutboxPublisherAdapter::toEvent)
            .toList();
    }

    @Override
    public List<MurabahaOutboxEvent> findByMandateIds(Collection<String> mandateIds) {
        if (mandateIds == null || mandateIds.isEmpty()) {
            return List.of();
        }
        return repository.findByMandateIdInOrderByCeTimeAsc(mandateIds).stream()
            .map(JpaOutboxPublisherAdapter::toEvent)
            .toList();
    }

    private static MurabahaOutboxEvent toEvent(OutboxEventJpaEntity e) {
        return new MurabahaOutboxEvent(
            e.getCeId(),
            e.getCeType(),
            e.getCeSpecVersion(),
            e.getCeSource(),
            e.getCeTime(),
            e.getTraceparent(),
            e.getMandateId(),
            e.getTopic(),
            e.getPartitionKey(),
            e.getPayloadJson(),
            e.getConfirmedAt()
        );
    }
}
