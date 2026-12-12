package com.masrufi.framework.application.contracts;

import java.util.List;

/**
 * Immutable catalog descriptor for one Sharia-compliant Islamic financing contract model.
 */
public record IslamicContractSummary(
    IslamicContractType contractType,
    String displayName,
    String arabicTransliteration,
    String shariaStandard,
    String domainClass,
    String repositoryPort,
    String applicationServiceClass,
    String apiBasePath,
    String lifecycleStage,
    int migrationOrder,
    List<String> capabilities
) {}
