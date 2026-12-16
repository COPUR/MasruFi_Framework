package com.masrufi.framework.contracts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.masrufi.framework.application.murabaha.ContractCompatibilityProperties;
import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Bounded in-memory validator for AsyncAPI 3.0 event conformance and OpenAPI 3.1.0 backward
 * compatibility (MSF-32). Respects {@link ContractCompatibilityProperties} bounds and rollback flag.
 */
public class MurabahaContractCompatibilityValidator {

    private static final Set<String> HTTP_METHODS = Set.of("get", "post", "put", "patch", "delete");

    private final ContractCompatibilityProperties properties;
    private final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory());
    private final ObjectMapper jsonMapper = new ObjectMapper();

    public MurabahaContractCompatibilityValidator() {
        this(new ContractCompatibilityProperties());
    }

    public MurabahaContractCompatibilityValidator(ContractCompatibilityProperties properties) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
    }

    public record EventEnvelope(
        String topic,
        String ceId,
        String ceType,
        String ceSpecVersion,
        String ceSource,
        String ceTime,
        String traceparent,
        String mandateId,
        String payloadJson
    ) {}

    public List<String> findOpenApiBreakingChanges(Path baselinePath, Path candidatePath) throws IOException {
        if (!properties.isEnabled()) {
            return List.of();
        }
        String baselineRaw = readBounded(baselinePath);
        String candidateRaw = readBounded(candidatePath);
        return findOpenApiBreakingChanges(baselineRaw, candidateRaw);
    }

    public List<String> findOpenApiBreakingChanges(String baselineRaw, String candidateRaw) throws IOException {
        if (!properties.isEnabled()) {
            return List.of();
        }
        Objects.requireNonNull(baselineRaw, "baselineRaw must not be null");
        Objects.requireNonNull(candidateRaw, "candidateRaw must not be null");
        if (baselineRaw.length() > properties.getMaxSpecBytes()
            || candidateRaw.length() > properties.getMaxSpecBytes()) {
            throw new IllegalArgumentException(
                "OpenAPI spec exceeds maxSpecBytes=" + properties.getMaxSpecBytes()
            );
        }

        List<String> breaks = new ArrayList<>();
        if (candidateRaw.contains("nullable: true")) {
            breaks.add("Candidate OpenAPI spec uses OpenAPI 3.0 nullable: true instead of 3.1 type array");
        }
        JsonNode baseline = yamlMapper.readTree(baselineRaw);
        JsonNode candidate = yamlMapper.readTree(candidateRaw);

        String openapiVersion = candidate.path("openapi").asText("");
        if (!"3.1.0".equals(openapiVersion)) {
            breaks.add("Candidate openapi version must be 3.1.0 (was '" + openapiVersion + "')");
        }
        String dialect = candidate.path("jsonSchemaDialect").asText("");
        if (!"https://json-schema.org/draft/2020-12/schema".equals(dialect)) {
            breaks.add("Candidate jsonSchemaDialect must be Draft 2020-12 (was '" + dialect + "')");
        }

        JsonNode basePaths = baseline.path("paths");
        JsonNode candPaths = candidate.path("paths");
        Iterator<Map.Entry<String, JsonNode>> pathIt = basePaths.fields();
        while (pathIt.hasNext()) {
            Map.Entry<String, JsonNode> pathEntry = pathIt.next();
            String path = pathEntry.getKey();
            JsonNode basePathNode = pathEntry.getValue();
            JsonNode candPathNode = candPaths.path(path);
            if (candPathNode.isMissingNode()) {
                breaks.add("Removed path: " + path);
                continue;
            }
            Iterator<Map.Entry<String, JsonNode>> opIt = basePathNode.fields();
            while (opIt.hasNext()) {
                Map.Entry<String, JsonNode> opEntry = opIt.next();
                String method = opEntry.getKey().toLowerCase();
                if (!HTTP_METHODS.contains(method)) {
                    continue;
                }
                JsonNode baseOp = opEntry.getValue();
                JsonNode candOp = candPathNode.path(method);
                if (candOp.isMissingNode()) {
                    breaks.add("Removed operation: " + method.toUpperCase() + " " + path);
                    continue;
                }
                String opLabel = method.toUpperCase() + " " + path;
                compareParameters(opLabel, baseOp, candOp, baseline, candidate, breaks);
                compareRequestBody(opLabel, baseOp, candOp, baseline, candidate, breaks);
                compareSuccessResponses(opLabel, baseOp, candOp, baseline, candidate, breaks);
            }
        }
        return List.copyOf(breaks);
    }

    public List<String> validateAsyncApiEvents(Path asyncApiPath, List<EventEnvelope> events) throws IOException {
        if (!properties.isEnabled()) {
            return List.of();
        }
        String raw = readBounded(asyncApiPath);
        return validateAsyncApiEvents(raw, events);
    }

    public List<String> validateAsyncApiEvents(String asyncApiRaw, List<EventEnvelope> events) throws IOException {
        if (!properties.isEnabled()) {
            return List.of();
        }
        Objects.requireNonNull(asyncApiRaw, "asyncApiRaw must not be null");
        if (asyncApiRaw.length() > properties.getMaxSpecBytes()) {
            throw new IllegalArgumentException(
                "AsyncAPI spec exceeds maxSpecBytes=" + properties.getMaxSpecBytes()
            );
        }
        if (events == null || events.isEmpty()) {
            return List.of("No emitted events provided for AsyncAPI contract validation");
        }

        JsonNode asyncApi = yamlMapper.readTree(asyncApiRaw);
        List<String> errors = new ArrayList<>();
        if (!"3.0.0".equals(asyncApi.path("asyncapi").asText(""))) {
            errors.add("Expected AsyncAPI 3.0.0 specification");
        }
        String channelAddress = asyncApi.path("channels").path("amanahfiIslamicEvents").path("address").asText("");
        JsonNode schemas = asyncApi.path("components").path("schemas");
        SchemaRegistry registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
        Schema headersSchema = registry.getSchema(schemas.path("CloudEventsHeaders"));

        Map<String, Schema> payloadSchemasByType = new LinkedHashMap<>();
        Iterator<JsonNode> msgIt = asyncApi.path("components").path("messages").elements();
        while (msgIt.hasNext()) {
            JsonNode msg = msgIt.next();
            String eventType = msg.path("name").asText("");
            String payloadRef = msg.path("payload").path("$ref").asText("");
            if (!eventType.isBlank() && payloadRef.startsWith("#/components/schemas/")) {
                String schemaName = payloadRef.substring("#/components/schemas/".length());
                JsonNode payloadNode = schemas.path(schemaName);
                if (!payloadNode.isMissingNode()) {
                    payloadSchemasByType.put(eventType, registry.getSchema(payloadNode));
                }
            }
        }

        for (EventEnvelope ev : events) {
            if (!channelAddress.isBlank() && !channelAddress.equals(ev.topic())) {
                errors.add("Event " + ev.ceId() + " published to unexpected topic " + ev.topic()
                    + " (expected " + channelAddress + ")");
            }
            String headerJson = jsonMapper.writeValueAsString(Map.of(
                "ce_id", nullToEmpty(ev.ceId()),
                "ce_type", nullToEmpty(ev.ceType()),
                "ce_specversion", nullToEmpty(ev.ceSpecVersion()),
                "ce_source", nullToEmpty(ev.ceSource()),
                "ce_time", nullToEmpty(ev.ceTime()),
                "traceparent", nullToEmpty(ev.traceparent()),
                "mandateid", nullToEmpty(ev.mandateId())
            ));
            List<Error> headerErrors = headersSchema.validate(headerJson, InputFormat.JSON);
            if (!headerErrors.isEmpty()) {
                errors.add("CloudEventsHeaders validation failed for " + ev.ceType() + ": " + headerErrors);
            }
            Schema payloadSchema = payloadSchemasByType.get(ev.ceType());
            if (payloadSchema == null) {
                errors.add("Undeclared AsyncAPI message type: " + ev.ceType());
                continue;
            }
            List<Error> payloadErrors = payloadSchema.validate(ev.payloadJson(), InputFormat.JSON);
            if (!payloadErrors.isEmpty()) {
                errors.add("Payload validation failed for " + ev.ceType() + ": " + payloadErrors);
            }
        }
        return List.copyOf(errors);
    }

    private String readBounded(Path path) throws IOException {
        Objects.requireNonNull(path, "path must not be null");
        if (!Files.exists(path)) {
            throw new IOException("Contract file does not exist: " + path);
        }
        long size = Files.size(path);
        if (size > properties.getMaxSpecBytes()) {
            throw new IllegalArgumentException(
                "Contract file " + path + " size " + size + " exceeds maxSpecBytes=" + properties.getMaxSpecBytes()
            );
        }
        return Files.readString(path);
    }

    private void compareParameters(
        String opLabel,
        JsonNode baseOp,
        JsonNode candOp,
        JsonNode baseline,
        JsonNode candidate,
        List<String> breaks
    ) {
        Map<String, JsonNode> baseParams = indexParams(baseOp.path("parameters"), baseline);
        Map<String, JsonNode> candParams = indexParams(candOp.path("parameters"), candidate);
        for (String key : baseParams.keySet()) {
            if (!candParams.containsKey(key)) {
                breaks.add(opLabel + " removed parameter " + key);
            }
        }
        for (Map.Entry<String, JsonNode> entry : candParams.entrySet()) {
            if (!baseParams.containsKey(entry.getKey()) && entry.getValue().path("required").asBoolean(false)) {
                breaks.add(opLabel + " added new required parameter " + entry.getKey());
            }
        }
    }

    private void compareRequestBody(
        String opLabel,
        JsonNode baseOp,
        JsonNode candOp,
        JsonNode baseline,
        JsonNode candidate,
        List<String> breaks
    ) {
        JsonNode baseSchema = resolveSchema(
            baseOp.path("requestBody").path("content").path("application/json").path("schema"),
            baseline
        );
        JsonNode candSchema = resolveSchema(
            candOp.path("requestBody").path("content").path("application/json").path("schema"),
            candidate
        );
        if (baseSchema.isMissingNode()) {
            if (!candSchema.isMissingNode() && candOp.path("requestBody").path("required").asBoolean(false)) {
                breaks.add(opLabel + " added new required requestBody");
            }
            return;
        }
        if (candSchema.isMissingNode()) {
            breaks.add(opLabel + " removed requestBody schema");
            return;
        }
        Set<String> baseReq = requiredSet(baseSchema);
        Set<String> candReq = requiredSet(candSchema);
        for (String r : candReq) {
            if (!baseReq.contains(r)) {
                breaks.add(opLabel + " request added new required field '" + r + "'");
            }
        }
        JsonNode baseProps = baseSchema.path("properties");
        JsonNode candProps = candSchema.path("properties");
        Iterator<Map.Entry<String, JsonNode>> propIt = baseProps.fields();
        while (propIt.hasNext()) {
            Map.Entry<String, JsonNode> prop = propIt.next();
            String propName = prop.getKey();
            JsonNode candProp = resolveSchema(candProps.path(propName), candidate);
            if (candProp.isMissingNode()) {
                breaks.add(opLabel + " request removed property '" + propName + "'");
                continue;
            }
            JsonNode baseProp = resolveSchema(prop.getValue(), baseline);
            checkTightenedConstraints(opLabel + " request." + propName, baseProp, candProp, breaks);
        }
    }

    private void compareSuccessResponses(
        String opLabel,
        JsonNode baseOp,
        JsonNode candOp,
        JsonNode baseline,
        JsonNode candidate,
        List<String> breaks
    ) {
        JsonNode baseResps = baseOp.path("responses");
        JsonNode candResps = candOp.path("responses");
        Iterator<Map.Entry<String, JsonNode>> it = baseResps.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> entry = it.next();
            String code = entry.getKey();
            if (!code.startsWith("2")) {
                continue;
            }
            JsonNode candResp = candResps.path(code);
            if (candResp.isMissingNode()) {
                breaks.add(opLabel + " removed success response " + code);
                continue;
            }
            JsonNode baseSchema = resolveSchema(
                entry.getValue().path("content").path("application/json").path("schema"),
                baseline
            );
            JsonNode candSchema = resolveSchema(
                candResp.path("content").path("application/json").path("schema"),
                candidate
            );
            if (baseSchema.isMissingNode()) {
                continue;
            }
            if (candSchema.isMissingNode()) {
                breaks.add(opLabel + " response " + code + " removed JSON schema");
                continue;
            }
            Set<String> candReq = requiredSet(candSchema);
            for (String req : requiredSet(baseSchema)) {
                if (!candReq.contains(req)) {
                    breaks.add(opLabel + " response " + code + " removed required field '" + req + "'");
                }
            }
            JsonNode candProps = candSchema.path("properties");
            Iterator<Map.Entry<String, JsonNode>> propIt = baseSchema.path("properties").fields();
            while (propIt.hasNext()) {
                Map.Entry<String, JsonNode> prop = propIt.next();
                String propName = prop.getKey();
                JsonNode candProp = resolveSchema(candProps.path(propName), candidate);
                if (candProp.isMissingNode()) {
                    breaks.add(opLabel + " response " + code + " removed property '" + propName + "'");
                    continue;
                }
                JsonNode baseProp = resolveSchema(prop.getValue(), baseline);
                Set<String> baseTypes = typeSet(baseProp);
                Set<String> candTypes = typeSet(candProp);
                if (!baseTypes.isEmpty() && !candTypes.containsAll(baseTypes)) {
                    breaks.add(opLabel + " response " + code + "." + propName
                        + " changed type from " + baseTypes + " to " + candTypes);
                }
            }
        }
    }

    private void checkTightenedConstraints(String fieldLabel, JsonNode baseProp, JsonNode candProp, List<String> breaks) {
        Set<String> baseTypes = typeSet(baseProp);
        Set<String> candTypes = typeSet(candProp);
        if (!baseTypes.isEmpty() && !candTypes.containsAll(baseTypes)) {
            breaks.add(fieldLabel + " narrowed type from " + baseTypes + " to " + candTypes);
        }
        if (candProp.has("minimum") && (!baseProp.has("minimum")
            || candProp.path("minimum").asDouble() > baseProp.path("minimum").asDouble())) {
            breaks.add(fieldLabel + " tightened minimum constraint");
        }
        if (candProp.has("maximum") && (!baseProp.has("maximum")
            || candProp.path("maximum").asDouble() < baseProp.path("maximum").asDouble())) {
            breaks.add(fieldLabel + " tightened maximum constraint");
        }
        if (candProp.has("minLength") && (!baseProp.has("minLength")
            || candProp.path("minLength").asInt() > baseProp.path("minLength").asInt())) {
            breaks.add(fieldLabel + " tightened minLength constraint");
        }
        if (candProp.has("maxLength") && (!baseProp.has("maxLength")
            || candProp.path("maxLength").asInt() < baseProp.path("maxLength").asInt())) {
            breaks.add(fieldLabel + " tightened maxLength constraint");
        }
        if (baseProp.has("enum")) {
            Set<String> candEnums = new LinkedHashSet<>();
            candProp.path("enum").forEach(n -> candEnums.add(n.asText()));
            if (candProp.has("enum")) {
                for (JsonNode baseEnum : baseProp.path("enum")) {
                    if (!candEnums.contains(baseEnum.asText())) {
                        breaks.add(fieldLabel + " removed enum value '" + baseEnum.asText() + "'");
                    }
                }
            }
        }
    }

    private static Map<String, JsonNode> indexParams(JsonNode paramsNode, JsonNode root) {
        Map<String, JsonNode> indexed = new LinkedHashMap<>();
        if (paramsNode != null && paramsNode.isArray()) {
            for (JsonNode p : paramsNode) {
                JsonNode resolved = resolveRef(p, root, "#/components/parameters/");
                String key = resolved.path("in").asText("") + ":" + resolved.path("name").asText("");
                if (!key.equals(":")) {
                    indexed.put(key, resolved);
                }
            }
        }
        return indexed;
    }

    private static JsonNode resolveSchema(JsonNode node, JsonNode root) {
        return resolveRef(node, root, "#/components/schemas/");
    }

    private static JsonNode resolveRef(JsonNode node, JsonNode root, String prefix) {
        if (node == null || node.isMissingNode()) {
            return com.fasterxml.jackson.databind.node.MissingNode.getInstance();
        }
        JsonNode cur = node;
        int depth = 0;
        while (cur.has("$ref") && depth < 8) {
            String ref = cur.path("$ref").asText("");
            if (!ref.startsWith(prefix)) {
                break;
            }
            String name = ref.substring(prefix.length());
            String section = prefix.substring("#/components/".length(), prefix.length() - 1);
            cur = root.path("components").path(section).path(name);
            depth++;
        }
        return cur;
    }

    private static Set<String> requiredSet(JsonNode schema) {
        Set<String> req = new LinkedHashSet<>();
        schema.path("required").forEach(n -> req.add(n.asText()));
        return req;
    }

    private static Set<String> typeSet(JsonNode prop) {
        Set<String> types = new LinkedHashSet<>();
        JsonNode typeNode = prop.path("type");
        if (typeNode.isTextual()) {
            types.add(typeNode.asText());
        } else if (typeNode.isArray()) {
            typeNode.forEach(n -> types.add(n.asText()));
        }
        return types;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
