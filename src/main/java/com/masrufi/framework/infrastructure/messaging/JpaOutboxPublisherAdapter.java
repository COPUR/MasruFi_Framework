package com.masrufi.framework.infrastructure.messaging;

import com.masrufi.framework.application.murabaha.MurabahaOutboxEvent;
import com.masrufi.framework.application.murabaha.MurabahaOutboxProperties;
import com.masrufi.framework.application.murabaha.OutboxPublishPort;
import com.masrufi.framework.application.murabaha.ProductFamilyBoundaryGuard;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventSpringDataRepository;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Component;

/**
 * Transactional JPA outbox publisher persisting CloudEvents 1.0 records in the active ACID unit of work
 * with Pageable-bounded outbox reads configured via {@link MurabahaOutboxProperties}.
 */
@Component
@Primary
@ConditionalOnProperty(name = "masrufi.outbox.kafka.enabled", havingValue = "false", matchIfMissing = true)
public class JpaOutboxPublisherAdapter implements OutboxPublishPort {

    private final OutboxEventSpringDataRepository repository;
    private final MurabahaOutboxProperties outboxProperties;
    private final ProductFamilyBoundaryGuard boundaryGuard;

    @Autowired
    public JpaOutboxPublisherAdapter(
        OutboxEventSpringDataRepository repository,
        ObjectProvider<MurabahaOutboxProperties> outboxPropertiesProvider,
        ObjectProvider<ProductFamilyBoundaryGuard> boundaryGuardProvider
    ) {
        this(
            repository,
            outboxPropertiesProvider != null
                ? outboxPropertiesProvider.getIfAvailable(MurabahaOutboxProperties::new)
                : new MurabahaOutboxProperties(),
            boundaryGuardProvider != null
                ? boundaryGuardProvider.getIfAvailable(ProductFamilyBoundaryGuard::new)
                : new ProductFamilyBoundaryGuard()
        );
    }

    public JpaOutboxPublisherAdapter(OutboxEventSpringDataRepository repository) {
        this(repository, new MurabahaOutboxProperties(), new ProductFamilyBoundaryGuard());
    }

    public JpaOutboxPublisherAdapter(
        OutboxEventSpringDataRepository repository,
        MurabahaOutboxProperties outboxProperties
    ) {
        this(repository, outboxProperties, new ProductFamilyBoundaryGuard());
    }

    public JpaOutboxPublisherAdapter(
        OutboxEventSpringDataRepository repository,
        MurabahaOutboxProperties outboxProperties,
        ProductFamilyBoundaryGuard boundaryGuard
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.outboxProperties = Objects.requireNonNull(outboxProperties, "outboxProperties must not be null");
        this.boundaryGuard = Objects.requireNonNull(boundaryGuard, "boundaryGuard must not be null");
    }

    @Override
    public PublishConfirmation publish(MurabahaOutboxEvent event) {
        boundaryGuard.assertOutboxEventAllowed(event);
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
        return repository.findByPartitionKeyOrderByCeTimeAscCeIdAsc(caseId, queryBound()).stream()
            .map(JpaOutboxPublisherAdapter::toEvent)
            .toList();
    }

    @Override
    public List<MurabahaOutboxEvent> findAll() {
        return repository.findAllByOrderByCeTimeAscCeIdAsc(queryBound()).stream()
            .map(JpaOutboxPublisherAdapter::toEvent)
            .toList();
    }

    @Override
    public List<MurabahaOutboxEvent> findByMandateIds(Collection<String> mandateIds) {
        if (mandateIds == null || mandateIds.isEmpty()) {
            return List.of();
        }
        return repository.findByMandateIdInOrderByCeTimeAscCeIdAsc(mandateIds, queryBound()).stream()
            .map(JpaOutboxPublisherAdapter::toEvent)
            .toList();
    }

    private Pageable queryBound() {
        return PageRequest.of(0, outboxProperties.getQueryLimit());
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
