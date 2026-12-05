package com.masrufi.framework.application.murabaha;

import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import java.util.Optional;

public interface MurabahaCaseRepositoryPort {

    MurabahaFinancingCase save(MurabahaFinancingCase financingCase);

    Optional<MurabahaFinancingCase> findById(String caseId);

    Optional<MurabahaFinancingCase> findByIdForUpdate(String caseId);
}
