package com.masrufi.framework.application.murabaha;

import com.masrufi.framework.domain.murabaha.journey.MurabahaCaseStatus;
import java.time.Instant;
import java.util.List;

/**
 * Port for persisting durable pre-signature Murabaha markup amendment audit trail entries.
 */
public interface MurabahaMarkupAmendmentPort {

    MarkupAmendmentRecord recordAmendment(MarkupAmendmentRecord record);

    List<MarkupAmendmentRecord> findByCaseId(String caseId);

    record MarkupAmendmentRecord(
        String amendmentId,
        String caseId,
        String mandateId,
        String actorId,
        long previousMarkupMinor,
        long newMarkupMinor,
        long previousTotalSaleMinor,
        long newTotalSaleMinor,
        String currency,
        MurabahaCaseStatus caseStatusAtAmendment,
        String reason,
        String idempotencyKey,
        Instant amendedAt
    ) {}
}
