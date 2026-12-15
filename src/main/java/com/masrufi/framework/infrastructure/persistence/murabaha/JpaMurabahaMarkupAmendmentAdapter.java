package com.masrufi.framework.infrastructure.persistence.murabaha;

import com.masrufi.framework.application.murabaha.MurabahaMarkupAmendmentPort;
import java.util.List;
import org.springframework.stereotype.Repository;

@Repository
public class JpaMurabahaMarkupAmendmentAdapter implements MurabahaMarkupAmendmentPort {

    private final MurabahaMarkupAmendmentSpringDataRepository repository;

    public JpaMurabahaMarkupAmendmentAdapter(MurabahaMarkupAmendmentSpringDataRepository repository) {
        this.repository = repository;
    }

    @Override
    public MarkupAmendmentRecord recordAmendment(MarkupAmendmentRecord record) {
        MurabahaMarkupAmendmentJpaEntity saved = repository.saveAndFlush(new MurabahaMarkupAmendmentJpaEntity(
            record.amendmentId(),
            record.caseId(),
            record.mandateId(),
            record.actorId(),
            record.previousMarkupMinor(),
            record.newMarkupMinor(),
            record.previousTotalSaleMinor(),
            record.newTotalSaleMinor(),
            record.currency(),
            record.caseStatusAtAmendment(),
            record.reason(),
            record.idempotencyKey(),
            record.amendedAt(),
            true
        ));
        return toRecord(saved);
    }

    @Override
    public List<MarkupAmendmentRecord> findByCaseId(String caseId) {
        return repository.findByCaseIdOrderByAmendedAtAsc(caseId).stream()
            .map(JpaMurabahaMarkupAmendmentAdapter::toRecord)
            .toList();
    }

    private static MarkupAmendmentRecord toRecord(MurabahaMarkupAmendmentJpaEntity e) {
        return new MarkupAmendmentRecord(
            e.getAmendmentId(),
            e.getCaseId(),
            e.getMandateId(),
            e.getActorId(),
            e.getPreviousMarkupMinor(),
            e.getNewMarkupMinor(),
            e.getPreviousTotalSaleMinor(),
            e.getNewTotalSaleMinor(),
            e.getCurrency(),
            e.getCaseStatusAtAmendment(),
            e.getReason(),
            e.getIdempotencyKey(),
            e.getAmendedAt()
        );
    }
}
