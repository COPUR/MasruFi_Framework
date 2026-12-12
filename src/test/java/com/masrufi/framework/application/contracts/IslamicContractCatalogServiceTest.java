package com.masrufi.framework.application.contracts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class IslamicContractCatalogServiceTest {

    private final IslamicContractCatalogService service = new IslamicContractCatalogService();

    @Test
    void listsAllSixCompiledIslamicContractModelsInDeterministicOrder() throws Exception {
        List<IslamicContractSummary> contracts = service.listContracts();
        assertEquals(6, contracts.size());
        assertEquals(
            List.of(
                IslamicContractType.MURABAHA,
                IslamicContractType.QARD_HASSAN,
                IslamicContractType.IJARAH,
                IslamicContractType.MUSHARAKAH,
                IslamicContractType.ISTISNA,
                IslamicContractType.SALAM
            ),
            contracts.stream().map(IslamicContractSummary::contractType).toList()
        );

        int expectedSeq = 1;
        for (IslamicContractSummary summary : contracts) {
            assertEquals(expectedSeq++, summary.migrationOrder());
            assertTrue(summary.domainClass().startsWith("com.masrufi.framework.domain."));
            Class.forName(summary.domainClass());
            assertTrue(summary.repositoryPort().startsWith("com.masrufi.framework.infrastructure.persistence."));
            Class.forName(summary.repositoryPort());
        }

        IslamicContractSummary murabaha = contracts.get(0);
        assertEquals("PRODUCTION_E2E", murabaha.lifecycleStage());
        assertTrue(murabaha.capabilities().containsAll(List.of(
            "CREATE", "SHARIA_SCREEN", "HITL_SIGN", "SCHEDULE", "REPAY", "EARLY_SETTLE_CLOSE"
        )));

        IslamicContractSummary qardHassan = contracts.get(1);
        assertEquals("SERVICE_API_LIVE", qardHassan.lifecycleStage());
    }

    @Test
    void resolvesContractTypeCaseInsensitivelyAndFailsClosedForUnknownType() {
        IslamicContractSummary found = service.getContract("murabaha");
        assertEquals(IslamicContractType.MURABAHA, found.contractType());
        assertEquals("AAOIFI FAS-2 / FAS-28", found.shariaStandard());

        assertThrows(IslamicContractNotFoundException.class, () -> service.getContract("unknown-contract"));
        assertThrows(IslamicContractNotFoundException.class, () -> service.getContract("   "));
    }
}
