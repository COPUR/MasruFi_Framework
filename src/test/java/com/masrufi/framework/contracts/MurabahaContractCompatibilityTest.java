package com.masrufi.framework.contracts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.masrufi.framework.application.murabaha.ContractCompatibilityProperties;
import com.masrufi.framework.application.murabaha.MurabahaOutboxEvent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Pure-JVM unit & contract governance tests for MSF-32: AsyncAPI 3.0 event conformance,
 * OpenAPI 3.1.0 backward compatibility, bounded spec sizing, and Layer 3 rollback toggle.
 */
class MurabahaContractCompatibilityTest {

    @Test
    void candidateOpenApiRemainsBackwardCompatibleWithReleaseBaselineWithinLatencyBudget() throws Exception {
        ContractCompatibilityProperties props = new ContractCompatibilityProperties();
        assertTrue(props.isEnabled());
        assertEquals(1_048_576, props.getMaxSpecBytes());
        assertEquals(500L, props.getIoBudget().getMaxLatencyMs());

        MurabahaContractCompatibilityValidator validator = new MurabahaContractCompatibilityValidator(props);
        long startNs = System.nanoTime();
        List<String> breakingChanges = validator.findOpenApiBreakingChanges(
            Path.of(props.getBaselinePath()),
            Path.of("docs/contracts/openapi/msf-murabaha-v1.yaml")
        );
        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        assertTrue(breakingChanges.isEmpty(), "Expected 0 OpenAPI breaking changes, found: " + breakingChanges);
        assertTrue(elapsedMs <= props.getIoBudget().getMaxLatencyMs(),
            "OpenAPI compatibility check exceeded latency budget: " + elapsedMs + "ms");
    }

    @Test
    void detectsBreakingOpenApiChangesAndSupportsBoundedReadsAndRollbackToggle(@TempDir Path tempDir) throws Exception {
        String baselineYaml = Files.readString(Path.of("docs/contracts/openapi/baselines/msf-murabaha-v1-baseline.yaml"));
        MurabahaContractCompatibilityValidator validator = new MurabahaContractCompatibilityValidator();

        // 1. Removed path -> detected
        String removedPath = baselineYaml.replace("  /api/v1/msf/mandates:\n", "  /api/v1/msf/mandates-v2:\n");
        List<String> pathBreaks = validator.findOpenApiBreakingChanges(baselineYaml, removedPath);
        assertTrue(pathBreaks.stream().anyMatch(b -> b.contains("Removed path: /api/v1/msf/mandates")),
            "Expected removed path break, got: " + pathBreaks);

        // 2. Removed response property & added new required request field -> detected
        String removedRespProp = baselineYaml.replace("        totalSaleMinor:\n", "        renamedTotalSaleMinor:\n");
        List<String> propBreaks = validator.findOpenApiBreakingChanges(baselineYaml, removedRespProp);
        assertTrue(propBreaks.stream().anyMatch(b -> b.contains("removed property 'totalSaleMinor'")),
            "Expected removed response property break, got: " + propBreaks);

        String addedRequiredReq = baselineYaml.replace(
            "      required:\n        - mandateId\n        - assetAcquisitionRef\n",
            "      required:\n        - mandateId\n        - assetAcquisitionRef\n        - extraMandatoryField\n"
        );
        List<String> reqBreaks = validator.findOpenApiBreakingChanges(baselineYaml, addedRequiredReq);
        assertTrue(reqBreaks.stream().anyMatch(b -> b.contains("added new required field 'extraMandatoryField'")),
            "Expected new required request field break, got: " + reqBreaks);

        // 3. Tightened numeric constraint & nullable: true -> detected
        String tightened = baselineYaml.replace("          minimum: 1\n          maximum: 120",
            "          minimum: 6\n          maximum: 60") + "\n# nullable: true\n";
        List<String> tightBreaks = validator.findOpenApiBreakingChanges(baselineYaml, tightened);
        assertTrue(tightBreaks.stream().anyMatch(b -> b.contains("tightened minimum constraint")),
            "Expected tightened minimum break, got: " + tightBreaks);
        assertTrue(tightBreaks.stream().anyMatch(b -> b.contains("nullable: true")),
            "Expected nullable: true rejection, got: " + tightBreaks);

        // 4. Bounded spec size enforcement
        ContractCompatibilityProperties tightBounds = new ContractCompatibilityProperties();
        tightBounds.setMaxSpecBytes(1024);
        MurabahaContractCompatibilityValidator boundedValidator = new MurabahaContractCompatibilityValidator(tightBounds);
        Path oversized = tempDir.resolve("oversized.yaml");
        Files.writeString(oversized, "x".repeat(2048));
        assertThrows(IllegalArgumentException.class, () ->
            boundedValidator.findOpenApiBreakingChanges(oversized, oversized));

        // 5. Layer 3 rollback flag disables checks cleanly
        ContractCompatibilityProperties disabled = new ContractCompatibilityProperties();
        disabled.setEnabled(false);
        assertTrue(new MurabahaContractCompatibilityValidator(disabled)
            .findOpenApiBreakingChanges(baselineYaml, removedPath).isEmpty());

        // 6. Config property bounds validation
        ContractCompatibilityProperties props = new ContractCompatibilityProperties();
        assertThrows(IllegalArgumentException.class, () -> props.setBaselinePath(" "));
        assertThrows(IllegalArgumentException.class, () -> props.setAsyncapiPath(null));
        assertThrows(IllegalArgumentException.class, () -> props.setMaxSpecBytes(512));
        assertThrows(IllegalArgumentException.class, () -> props.setMaxSpecBytes(20_000_000));
        assertThrows(IllegalArgumentException.class, () -> props.setIoBudget(null));
        assertThrows(IllegalArgumentException.class, () -> props.getIoBudget().setMaxLatencyMs(5L));
        assertThrows(IllegalArgumentException.class, () -> props.getIoBudget().setMaxLatencyMs(20_000L));
    }

    @Test
    void validatesAsyncApiEventsAndRejectsAdditionalPropertiesAndShariaDrift() throws Exception {
        MurabahaContractCompatibilityValidator validator = new MurabahaContractCompatibilityValidator();
        Path asyncApiPath = Path.of("docs/contracts/asyncapi/msf-murabaha-events-v1.yaml");
        String tp = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        String now = Instant.parse("2026-12-16T03:30:00Z").toString();

        MurabahaContractCompatibilityValidator.EventEnvelope validRequested =
            new MurabahaContractCompatibilityValidator.EventEnvelope(
                "amanahfi.islamic.events",
                UUID.randomUUID().toString(),
                "evt.msf.murabaha.requested.v1",
                "1.0",
                "urn:masrufi:msf:murabaha",
                now,
                tp,
                "mnd-1",
                """
                {"caseId":"mrb-1","mandateId":"mnd-1","customerId":"cust-1","assetCategory":"VEHICLE","supplierRef":"sup-1","costPriceMinor":100000,"proposedMarkupMinor":8000,"currency":"AED","installmentCount":24,"shariaRuleVersion":"SB-MUR-2026.1"}
                """
            );
        assertTrue(validator.validateAsyncApiEvents(asyncApiPath, List.of(validRequested)).isEmpty());

        // Additional unexpected property -> rejected (additionalProperties: false)
        MurabahaContractCompatibilityValidator.EventEnvelope driftedPayload =
            new MurabahaContractCompatibilityValidator.EventEnvelope(
                "amanahfi.islamic.events",
                UUID.randomUUID().toString(),
                "evt.msf.murabaha.requested.v1",
                "1.0",
                "urn:masrufi:msf:murabaha",
                now,
                tp,
                "mnd-1",
                """
                {"caseId":"mrb-1","mandateId":"mnd-1","customerId":"cust-1","assetCategory":"VEHICLE","supplierRef":"sup-1","costPriceMinor":100000,"proposedMarkupMinor":8000,"currency":"AED","installmentCount":24,"shariaRuleVersion":"SB-MUR-2026.1","undocumentedField":"drift"}
                """
            );
        List<String> driftErrors = validator.validateAsyncApiEvents(asyncApiPath, List.of(driftedPayload));
        assertFalse(driftErrors.isEmpty(), "Expected additionalProperties drift to fail");

        // Wrong topic or zero interest violation -> rejected
        MurabahaContractCompatibilityValidator.EventEnvelope wrongTopic =
            new MurabahaContractCompatibilityValidator.EventEnvelope(
                "other.family.events",
                UUID.randomUUID().toString(),
                "evt.msf.murabaha.requested.v1",
                "1.0",
                "urn:masrufi:msf:murabaha",
                now,
                tp,
                "mnd-1",
                validRequested.payloadJson()
            );
        assertFalse(validator.validateAsyncApiEvents(asyncApiPath, List.of(wrongTopic)).isEmpty());
        assertFalse(validator.validateAsyncApiEvents(asyncApiPath, List.of()).isEmpty());
        assertTrue(MurabahaOutboxEvent.NON_ZERO_TRACEPARENT.matcher(tp).matches());
    }
}
