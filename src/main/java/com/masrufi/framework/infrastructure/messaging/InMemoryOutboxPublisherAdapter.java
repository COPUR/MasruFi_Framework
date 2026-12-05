package com.masrufi.framework.infrastructure.messaging;

import com.masrufi.framework.application.murabaha.MurabahaOutboxEvent;
import com.masrufi.framework.application.murabaha.OutboxPublishPort;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * In-process outbox publisher adapter that synchronously awaits publish confirmation.
 */
@Component
@ConditionalOnProperty(name = "masrufi.outbox.kafka.enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryOutboxPublisherAdapter implements OutboxPublishPort {

    private final List<MurabahaOutboxEvent> published = new CopyOnWriteArrayList<>();

    @Override
    public PublishConfirmation publish(MurabahaOutboxEvent event) {
        try {
            PublishConfirmation confirmation = CompletableFuture.supplyAsync(() -> {
                Instant confirmedAt = Instant.now();
                published.add(event.withConfirmedAt(confirmedAt));
                return new PublishConfirmation(event.ceId(), confirmedAt);
            }).get();
            return confirmation;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted awaiting outbox publish confirmation", ex);
        } catch (ExecutionException ex) {
            throw new IllegalStateException("Failed to confirm outbox publish", ex.getCause());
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
}
