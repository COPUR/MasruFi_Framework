package com.masrufi.framework.acceptance.msf42;

import static org.assertj.core.api.Assertions.assertThat;

import com.masrufi.framework.application.murabaha.AgentMandateRepositoryPort;
import com.masrufi.framework.contracts.MurabahaContractCompatibilityValidator;
import com.masrufi.framework.domain.murabaha.journey.AgentMandate;
import com.masrufi.framework.domain.murabaha.journey.MurabahaCaseStatus;
import com.masrufi.framework.domain.murabaha.journey.MurabahaFinancingCase;
import com.masrufi.framework.domain.murabaha.journey.ShariaBoardRuleCatalog;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventJpaEntity;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * Shared fixture builder and AsyncAPI 3.0 contract verifier for MSF-42 acceptance and integration tests.
 * Intentionally carries no Cucumber step annotations so {@code com.masrufi.framework.acceptance}
 * remains the sole step-definition glue namespace.
 */
public final class Msf42StandaloneSteps {

    public static final Path MURABAHA_ASYNCAPI_PATH =
        Path.of("docs/contracts/asyncapi/msf-murabaha-events-v1.yaml");

    private static final Instant MANDATE_EXPIRY = Instant.parse("2028-12-31T00:00:00Z");

    private Msf42StandaloneSteps() {}

    public static AgentMandate saveMandate(
        AgentMandateRepositoryPort mandateRepository,
        String mandateId,
        String agentId,
        String customerId
    ) {
        return mandateRepository.save(new AgentMandate(
            mandateId,
            agentId,
            customerId,
            Set.of("msf:murabaha:request", "msf:murabaha:screen", "msf:murabaha:contract", "msf:murabaha:schedule"),
            20_000_000L,
            50_000_000L,
            "AED",
            Set.of("VEHICLE"),
            MANDATE_EXPIRY
        ));
    }

    public static MurabahaFinancingCase createPreparedCaseWithOwnership(
        ShariaBoardRuleCatalog ruleCatalog,
        String caseId,
        String mandateId,
        String customerId
    ) {
        MurabahaFinancingCase financingCase = MurabahaFinancingCase.request(
            caseId,
            mandateId,
            customerId,
            "VEHICLE",
            "Electric SUV",
            "SUP-1",
            10_000_000L,
            800_000L,
            "AED",
            12,
            "SB-MUR-2026.1"
        );
        financingCase.screen(ruleCatalog, true, true, Instant.parse("2026-01-01T08:00:00Z"));
        financingCase.recordFinancierAssetOwnership(true, "ACQ-42", "OWN-42", Instant.parse("2026-01-01T09:00:00Z"));
        financingCase.prepareContract("ACQ-42");
        return financingCase;
    }

    public static MurabahaFinancingCase createSignedCase(
        ShariaBoardRuleCatalog ruleCatalog,
        String caseId,
        String mandateId,
        String customerId
    ) {
        MurabahaFinancingCase financingCase = createPreparedCaseWithOwnership(ruleCatalog, caseId, mandateId, customerId);
        financingCase.recordHumanSignature("SIGNER-42", "SIG-42", true, Instant.parse("2026-01-01T10:00:00Z"));
        return financingCase;
    }

    public static MurabahaFinancingCase createMissingOwnershipCase(
        String caseId,
        String mandateId,
        String customerId
    ) {
        return MurabahaFinancingCase.rehydrate(
            caseId,
            mandateId,
            customerId,
            "VEHICLE",
            "Sedan",
            "SUP-1",
            10_000_000L,
            800_000L,
            "AED",
            12,
            "SB-MUR-2026.1",
            MurabahaCaseStatus.SHARIA_APPROVED,
            List.of("Approved"),
            null,
            null,
            null,
            null,
            false,
            List.of(),
            0L
        );
    }

    public static void assertEventsConformToAsyncApi(List<OutboxEventJpaEntity> events) throws IOException {
        assertThat(events).isNotEmpty();
        MurabahaContractCompatibilityValidator validator = new MurabahaContractCompatibilityValidator();
        List<MurabahaContractCompatibilityValidator.EventEnvelope> envelopes = events.stream()
            .map(e -> new MurabahaContractCompatibilityValidator.EventEnvelope(
                e.getTopic(),
                e.getCeId(),
                e.getCeType(),
                e.getCeSpecVersion(),
                e.getCeSource(),
                e.getCeTime().toString(),
                e.getTraceparent(),
                e.getMandateId(),
                e.getPayloadJson()
            ))
            .toList();
        assertThat(validator.validateAsyncApiEvents(MURABAHA_ASYNCAPI_PATH, envelopes))
            .as("All emitted MSF-42 outbox events must conform strictly to AsyncAPI 3.0")
            .isEmpty();
    }
}
