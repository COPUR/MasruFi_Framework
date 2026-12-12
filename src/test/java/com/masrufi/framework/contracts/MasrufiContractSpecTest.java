package com.masrufi.framework.contracts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.masrufi.framework.application.audit.AuditService;
import com.masrufi.framework.application.loan.LoanOrchestrationService;
import com.masrufi.framework.application.murabaha.IdempotencyRepositoryPort;
import com.masrufi.framework.application.murabaha.MurabahaOutboxEvent;
import com.masrufi.framework.application.murabaha.OutboxPublishPort;
import com.masrufi.framework.application.service.CreateLoanCommand;
import com.masrufi.framework.application.service.InMemoryQardHassanLoanRepository;
import com.masrufi.framework.application.service.LoanService;
import com.masrufi.framework.application.waterfall.PaymentWaterfallCommand;
import com.masrufi.framework.application.waterfall.WaterfallAccountMode;
import com.masrufi.framework.domain.common.Money;
import com.masrufi.framework.domain.qardhassan.QardHassanLoan;
import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;

class MasrufiContractSpecTest {

    private final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory());

    @Test
    void openApi31AsyncApi30AndManifestAreConsistentAndStrictlyTyped() throws Exception {
        Path openApiPath = Path.of("docs/contracts/openapi/msf-murabaha-v1.yaml");
        Path asyncApiPath = Path.of("docs/contracts/asyncapi/msf-murabaha-events-v1.yaml");
        Path manifestPath = Path.of("api-manifest.yaml");

        assertTrue(Files.exists(openApiPath));
        assertTrue(Files.exists(asyncApiPath));
        assertTrue(Files.exists(manifestPath));

        String openApiRaw = Files.readString(openApiPath);
        assertFalse(openApiRaw.contains("nullable: true"), "OpenAPI 3.1 must not use OpenAPI 3.0 nullable: true");

        JsonNode openApi = yamlMapper.readTree(openApiRaw);
        assertEquals("3.1.0", openApi.path("openapi").asText());
        assertEquals("https://json-schema.org/draft/2020-12/schema", openApi.path("jsonSchemaDialect").asText());
        assertNotNull(openApi.path("paths").get("/api/v1/msf/murabaha/requests"));
        assertNotNull(openApi.path("paths").get("/api/v1/msf/murabaha/requests/{caseId}/sign"));
        assertNotNull(openApi.path("components").path("schemas").get("ProblemDetails"));

        JsonNode asyncApi = yamlMapper.readTree(Files.readString(asyncApiPath));
        assertEquals("3.0.0", asyncApi.path("asyncapi").asText());
        assertEquals(
            "amanahfi.islamic.events",
            asyncApi.path("channels").path("amanahfiIslamicEvents").path("address").asText()
        );

        JsonNode schemas = asyncApi.path("components").path("schemas");
        for (String schemaName : new String[] {
            "CloudEventsHeaders",
            "MurabahaRequestedPayload",
            "MurabahaShariaScreenedPayload",
            "MurabahaContractPreparedPayload",
            "MurabahaContractSignedPayload",
            "MurabahaScheduleGeneratedPayload",
            "MurabahaAuditDecisionPayload"
        }) {
            JsonNode schema = schemas.path(schemaName);
            assertFalse(schema.isMissingNode(), "Missing schema " + schemaName);
            assertFalse(
                schema.path("additionalProperties").asBoolean(true),
                schemaName + " must set additionalProperties: false"
            );
        }

        JsonNode manifest = yamlMapper.readTree(Files.readString(manifestPath));
        assertEquals("MSF", manifest.path("productFamily").asText());
        for (JsonNode iface : manifest.path("interfaces")) {
            assertTrue(Files.exists(Path.of(iface.path("path").asText())));
        }

        Path aiOpenApiPath = Path.of("docs/contracts/openapi/msf-ai-assistant-v1.yaml");
        String aiOpenApiRaw = Files.readString(aiOpenApiPath);
        assertFalse(aiOpenApiRaw.contains("nullable: true"), "AI OpenAPI 3.1 must not use nullable: true");
        JsonNode aiOpenApi = yamlMapper.readTree(aiOpenApiRaw);
        assertEquals("3.1.0", aiOpenApi.path("openapi").asText());
        assertNotNull(aiOpenApi.path("paths").get("/api/v1/ai/analyze/loan-application"));
        assertNotNull(aiOpenApi.path("paths").get("/api/v1/ai/analyses/{analysisId}"));

        Path loansOpenApiPath = Path.of("docs/contracts/openapi/msf-loans-v1.yaml");
        assertTrue(Files.exists(loansOpenApiPath));
        String loansOpenApiRaw = Files.readString(loansOpenApiPath);
        assertFalse(loansOpenApiRaw.contains("nullable: true"), "Loans OpenAPI 3.1 must not use nullable: true");
        JsonNode loansOpenApi = yamlMapper.readTree(loansOpenApiRaw);
        assertEquals("3.1.0", loansOpenApi.path("openapi").asText());
        assertEquals("https://json-schema.org/draft/2020-12/schema", loansOpenApi.path("jsonSchemaDialect").asText());
        assertNotNull(loansOpenApi.path("paths").get("/api/v1/loans"));
        assertNotNull(loansOpenApi.path("paths").get("/api/v1/loans/{loanId}"));
        assertNotNull(loansOpenApi.path("paths").get("/api/v1/loans/{loanId}/payments"));
        assertNotNull(loansOpenApi.path("paths").get("/api/v1/loans/{loanId}/payments/waterfall"));
        assertFalse(
            loansOpenApi.path("components").path("schemas")
                .path("WaterfallAllocationResponse").path("properties")
                .path("charityAmountRouted").isMissingNode(),
            "WaterfallAllocationResponse OpenAPI schema must expose charityAmountRouted"
        );

        Path loanAsyncApiPath = Path.of("docs/contracts/asyncapi/msf-loan-events-v1.yaml");
        assertTrue(Files.exists(loanAsyncApiPath), "Missing docs/contracts/asyncapi/msf-loan-events-v1.yaml");
        JsonNode loanAsyncApi = yamlMapper.readTree(Files.readString(loanAsyncApiPath));
        assertEquals("3.0.0", loanAsyncApi.path("asyncapi").asText());
        assertEquals(
            "amanahfi.islamic.events",
            loanAsyncApi.path("channels").path("amanahfiIslamicEvents").path("address").asText()
        );
        JsonNode loanSchemas = loanAsyncApi.path("components").path("schemas");
        for (String schemaName : new String[] {
            "CloudEventsHeaders",
            "LoanCreatedPayload",
            "LoanRepaymentProcessedPayload",
            "LoanWaterfallAllocatedPayload"
        }) {
            JsonNode schema = loanSchemas.path(schemaName);
            assertFalse(schema.isMissingNode(), "Missing loan event schema " + schemaName);
            assertFalse(
                schema.path("additionalProperties").asBoolean(true),
                schemaName + " must set additionalProperties: false"
            );
        }

        Path auditAsyncApiPath = Path.of("docs/contracts/asyncapi/msf-security-audit-events-v1.yaml");
        assertTrue(Files.exists(auditAsyncApiPath));
        JsonNode auditAsyncApi = yamlMapper.readTree(Files.readString(auditAsyncApiPath));
        assertEquals("3.0.0", auditAsyncApi.path("asyncapi").asText());
        assertEquals(
            "amanahfi.islamic.events",
            auditAsyncApi.path("channels").path("amanahfiIslamicEvents").path("address").asText()
        );
        JsonNode auditSchemas = auditAsyncApi.path("components").path("schemas");
        for (String schemaName : new String[] {
            "CloudEventsHeaders",
            "SecurityAuditPayload",
            "SecurityViolationPayload"
        }) {
            JsonNode schema = auditSchemas.path(schemaName);
            assertFalse(schema.isMissingNode(), "Missing security audit schema " + schemaName);
            assertFalse(
                schema.path("additionalProperties").asBoolean(true),
                schemaName + " must set additionalProperties: false"
            );
        }

        // Verify live AuditService outbox JSON validates strictly against msf-security-audit-events-v1.yaml schemas
        List<MurabahaOutboxEvent> emitted = new ArrayList<>();
        OutboxPublishPort recordingOutbox = new OutboxPublishPort() {
            @Override
            public PublishConfirmation publish(MurabahaOutboxEvent event) {
                emitted.add(event);
                return new PublishConfirmation(event.ceId(), Instant.now());
            }

            @Override
            public List<MurabahaOutboxEvent> findByCaseId(String caseId) {
                return List.of();
            }

            @Override
            public List<MurabahaOutboxEvent> findAll() {
                return List.copyOf(emitted);
            }

            @Override
            public List<MurabahaOutboxEvent> findByMandateIds(Collection<String> mandateIds) {
                return List.of();
            }
        };
        AuditService auditService = AuditService.inMemoryBacked(
            recordingOutbox,
            new ObjectMapper(),
            Clock.fixed(Instant.parse("2026-12-05T15:00:00Z"), ZoneOffset.UTC)
        );
        String fapiId = UUID.randomUUID().toString();
        auditService.recordUnifiedAudit(
            "evt.msf.loan.audit.v1",
            "urn:masrufi:msf:loans",
            "loan-controller-gateway",
            "LOAN_CREATED",
            "loan-123",
            "officer-1",
            "198.51.100.10",
            fapiId,
            "MasruFiClient/1.0",
            "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
            AuditService.OUTCOME_ALLOWED,
            "Loan created",
            Map.of("customerIpPresent", true, "fapiAuthDatePresent", true)
        );
        auditService.logDataAccess("AI_ANALYSIS_READ", "AI-ANALYSIS-1", "officer-1", "198.51.100.10", fapiId);
        auditService.logSecurityViolation("AI_ACCESS_DENIED", "Forbidden read", "attacker-1", "198.51.100.10", fapiId);

        SchemaRegistry registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
        Schema auditPayloadSchema = registry.getSchema(auditSchemas.path("SecurityAuditPayload"));
        Schema violationPayloadSchema = registry.getSchema(auditSchemas.path("SecurityViolationPayload"));
        assertEquals(3, emitted.size());
        List<Error> unifiedErrs = auditPayloadSchema.validate(emitted.get(0).payloadJson(), InputFormat.JSON);
        assertTrue(unifiedErrs.isEmpty(), "SecurityAuditPayload mismatch (with metadata): " + unifiedErrs);
        List<Error> accessErrs = auditPayloadSchema.validate(emitted.get(1).payloadJson(), InputFormat.JSON);
        assertTrue(accessErrs.isEmpty(), "SecurityAuditPayload mismatch (logDataAccess): " + accessErrs);
        List<Error> violErrs = violationPayloadSchema.validate(emitted.get(2).payloadJson(), InputFormat.JSON);
        assertTrue(violErrs.isEmpty(), "SecurityViolationPayload mismatch: " + violErrs);

        // Verify live LoanOrchestrationService evt.msf.loan.waterfall-allocated.v1 outbox JSON validates against msf-loan-events-v1.yaml
        var loanRepo = InMemoryQardHassanLoanRepository.create();
        LoanService loanService = new LoanService(loanRepo);
        var createdLoan = loanService.createLoan(new CreateLoanCommand(
            "lender-1",
            "borrower-1",
            new QardHassanLoan.Asset("EQUITY", "HLAL", new BigDecimal("5")),
            new Money(new BigDecimal("1000.00"), "USD"),
            LocalDate.now().plusMonths(3),
            "Contract test",
            fapiId
        ));
        Map<String, IdempotencyRepositoryPort.DurableIdempotencyRecord> idemMap = new ConcurrentHashMap<>();
        IdempotencyRepositoryPort inMemIdem = new IdempotencyRepositoryPort() {
            @Override
            public Optional<DurableIdempotencyRecord> findByScopeAndKeyForUpdate(String scope, String idempotencyKey) {
                return Optional.ofNullable(idemMap.get(DurableIdempotencyRecord.buildRecordId(scope, idempotencyKey)));
            }

            @Override
            public DurableIdempotencyRecord saveAndFlush(DurableIdempotencyRecord record) {
                idemMap.put(record.recordId(), record);
                return record;
            }

            @Override
            public void deleteAndFlush(String recordId) {
                idemMap.remove(recordId);
            }
        };
        LoanOrchestrationService orchestrationService = new LoanOrchestrationService(
            loanService,
            inMemIdem,
            recordingOutbox,
            new ObjectMapper().findAndRegisterModules(),
            Clock.fixed(Instant.parse("2026-12-05T15:00:00Z"), ZoneOffset.UTC)
        );
        LocalDate today = LocalDate.of(2026, 12, 5);
        orchestrationService.processWaterfallPayment(
            new PaymentWaterfallCommand(
                createdLoan.loanId(),
                "borrower-1",
                new Money(new BigDecimal("250.00"), "USD"),
                new Money(new BigDecimal("10.00"), "USD"),
                Money.ofZero("USD"),
                new Money(new BigDecimal("1000.00"), "USD"),
                new Money(new BigDecimal("500.00"), "USD"),
                20,
                WaterfallAccountMode.SHARIA_ZERO_RIBA,
                true,
                false,
                null,
                today,
                today,
                BigDecimal.ZERO,
                fapiId,
                "contract-wf-idem-1",
                "CONTRACT-WF-1"
            ),
            null,
            null,
            "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
            "loan-officer-1",
            true
        );
        MurabahaOutboxEvent wfOutbox = emitted.stream()
            .filter(e -> LoanOrchestrationService.EVENT_LOAN_WATERFALL_ALLOCATED.equals(e.ceType()))
            .findFirst()
            .orElseThrow();
        Schema wfPayloadSchema = registry.getSchema(loanSchemas.path("LoanWaterfallAllocatedPayload"));
        List<Error> wfErrs = wfPayloadSchema.validate(wfOutbox.payloadJson(), InputFormat.JSON);
        assertTrue(wfErrs.isEmpty(), "LoanWaterfallAllocatedPayload mismatch: " + wfErrs);
    }

    @Test
    void mainOpenApiDocAlignsWithMurabahaOpenApi31AndExcludesLegacyLoanStubs() throws Exception {
        Path mainOpenApiPath = Path.of("docs/api/openapi.yml");
        Path murabahaOpenApiPath = Path.of("docs/contracts/openapi/msf-murabaha-v1.yaml");
        Path manifestPath = Path.of("api-manifest.yaml");

        String mainRaw = Files.readString(mainOpenApiPath);
        assertFalse(mainRaw.contains("nullable: true"), "OpenAPI 3.1 must not use OpenAPI 3.0 nullable: true");

        JsonNode mainDoc = yamlMapper.readTree(mainRaw);
        JsonNode murabahaDoc = yamlMapper.readTree(Files.readString(murabahaOpenApiPath));

        assertEquals("3.1.0", mainDoc.path("openapi").asText(), "docs/api/openapi.yml must use OpenAPI 3.1.0");
        assertEquals(
            "https://json-schema.org/draft/2020-12/schema",
            mainDoc.path("jsonSchemaDialect").asText(),
            "docs/api/openapi.yml must declare Draft 2020-12 dialect"
        );

        JsonNode mainPaths = mainDoc.path("paths");
        assertTrue(mainPaths.has("/actuator/health"), "docs/api/openapi.yml must expose /actuator/health");
        assertFalse(mainPaths.has("/api/v1/auth/login"), "Legacy loan stub /api/v1/auth/login must be removed");
        assertFalse(mainPaths.has("/api/v1/customers"), "Legacy loan stub /api/v1/customers must be removed");
        assertFalse(
            mainPaths.has("/api/v1/loans/{loanId}/installments"),
            "Legacy loan stub /api/v1/loans/{loanId}/installments must be removed"
        );

        var pathNames = murabahaDoc.path("paths").fieldNames();
        int alignedCount = 0;
        while (pathNames.hasNext()) {
            String path = pathNames.next();
            assertTrue(mainPaths.has(path), "docs/api/openapi.yml missing aligned Murabaha path: " + path);
            alignedCount++;
        }
        assertTrue(alignedCount >= 12, "Expected at least 12 Murabaha endpoints aligned");
        assertTrue(mainPaths.has("/api/v1/msf/mandates/{mandateId}/revoke"));
        assertTrue(mainPaths.has("/api/v1/msf/murabaha/requests/{caseId}/instalments/{installmentNumber}/pay"));
        assertTrue(mainPaths.has("/api/v1/msf/murabaha/requests/{caseId}/settle"));

        JsonNode manifest = yamlMapper.readTree(Files.readString(manifestPath));
        List<String> cards = new ArrayList<>();
        manifest.path("kaneoCards").forEach(node -> cards.add(node.asText()));
        assertTrue(cards.contains("MSF-19"), "api-manifest.yaml kaneoCards must reference MSF-19");
    }

    @Test
    void murabahaCancellationRepaymentAndSettlementEventsValidateAgainstAsyncApi30() throws Exception {
        JsonNode asyncApi = yamlMapper.readTree(
            Files.readString(Path.of("docs/contracts/asyncapi/msf-murabaha-events-v1.yaml"))
        );
        JsonNode schemas = asyncApi.path("components").path("schemas");
        JsonNode messages = asyncApi.path("components").path("messages");
        JsonNode channelMessages = asyncApi.path("channels").path("amanahfiIslamicEvents").path("messages");

        for (String schemaName : List.of("MurabahaInstallmentPaidPayload", "MurabahaCaseSettledPayload")) {
            JsonNode schema = schemas.path(schemaName);
            assertFalse(schema.isMissingNode(), "Missing AsyncAPI schema: " + schemaName);
            assertFalse(
                schema.path("additionalProperties").asBoolean(true),
                schemaName + " must set additionalProperties: false"
            );
        }

        assertEquals("evt.msf.murabaha.instalment-paid.v1", messages.path("MurabahaInstallmentPaidEvent").path("name").asText());
        assertEquals("evt.msf.murabaha.case-settled.v1", messages.path("MurabahaCaseSettledEvent").path("name").asText());
        assertFalse(channelMessages.path("murabahaInstallmentPaid").isMissingNode());
        assertFalse(channelMessages.path("murabahaCaseSettled").isMissingNode());

        SchemaRegistry registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
        Schema paidSchema = registry.getSchema(schemas.path("MurabahaInstallmentPaidPayload"));
        Schema settledSchema = registry.getSchema(schemas.path("MurabahaCaseSettledPayload"));
        Schema auditSchema = registry.getSchema(schemas.path("MurabahaAuditDecisionPayload"));

        String validPaidJson = """
            {
              "paymentId": "pay-12345678",
              "caseId": "mrb-12345678",
              "mandateId": "mnd-12345678",
              "installmentNumber": 3,
              "amountDueMinor": 450000,
              "amountPaidMinor": 450000,
              "charityDonationMinor": 5000,
              "servicerIncomeMinor": 0,
              "interestAccruedMinor": 0,
              "outstandingBalanceMinor": 9450000,
              "currency": "AED",
              "paidAt": "2026-12-12T04:15:00Z"
            }
            """;
        assertTrue(paidSchema.validate(validPaidJson, InputFormat.JSON).isEmpty());

        String ribaViolatingPaidJson = validPaidJson.replace("\"interestAccruedMinor\": 0", "\"interestAccruedMinor\": 100");
        assertFalse(
            paidSchema.validate(ribaViolatingPaidJson, InputFormat.JSON).isEmpty(),
            "AsyncAPI schema must reject non-zero interestAccruedMinor"
        );

        String validSettledJson = """
            {
              "caseId": "mrb-12345678",
              "mandateId": "mnd-12345678",
              "settlementAmountMinor": 9900000,
              "earlySettlementPenaltyMinor": 0,
              "outstandingBalanceMinor": 0,
              "currency": "AED",
              "settledAt": "2026-12-12T04:16:00Z"
            }
            """;
        assertTrue(settledSchema.validate(validSettledJson, InputFormat.JSON).isEmpty());

        String penaltySettledJson = validSettledJson.replace("\"earlySettlementPenaltyMinor\": 0", "\"earlySettlementPenaltyMinor\": 500");
        assertFalse(
            settledSchema.validate(penaltySettledJson, InputFormat.JSON).isEmpty(),
            "AsyncAPI schema must reject non-zero earlySettlementPenaltyMinor"
        );

        String auditCancelJson = """
            {
              "caseId": "mrb-12345678",
              "mandateId": "mnd-12345678",
              "actorId": "sharia-auditor-01",
              "actorType": "SHARIA_AUDITOR",
              "decisionStage": "MANDATE_REVOKED_CANCEL",
              "outcome": "CANCELLED",
              "shariaRuleVersion": "SB-MUR-2026.1",
              "fapiInteractionId": "11111111-1111-4111-8111-111111111111",
              "occurredAt": "2026-12-12T04:17:00Z"
            }
            """;
        assertTrue(auditSchema.validate(auditCancelJson, InputFormat.JSON).isEmpty());

        String auditCharityJson = auditCancelJson
            .replace("\"actorType\": \"SHARIA_AUDITOR\"", "\"actorType\": \"CUSTOMER\"")
            .replace("\"decisionStage\": \"MANDATE_REVOKED_CANCEL\"", "\"decisionStage\": \"REPAY_INSTALMENT\"")
            .replace("\"outcome\": \"CANCELLED\"", "\"outcome\": \"CHARITY_SEGREGATED\"");
        assertTrue(auditSchema.validate(auditCharityJson, InputFormat.JSON).isEmpty());
    }
}
