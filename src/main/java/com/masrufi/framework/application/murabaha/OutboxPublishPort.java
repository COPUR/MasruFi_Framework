package com.masrufi.framework.application.murabaha;

import java.time.Instant;
import java.util.List;

public interface OutboxPublishPort {

    record PublishConfirmation(String ceId, Instant confirmedAt) {}

    PublishConfirmation publish(MurabahaOutboxEvent event);

    List<MurabahaOutboxEvent> findByCaseId(String caseId);

    List<MurabahaOutboxEvent> findAll();
}
