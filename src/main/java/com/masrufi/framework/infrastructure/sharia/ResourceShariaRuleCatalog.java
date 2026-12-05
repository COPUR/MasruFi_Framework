package com.masrufi.framework.infrastructure.sharia;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masrufi.framework.domain.murabaha.journey.ShariaBoardRuleCatalog;
import com.masrufi.framework.domain.murabaha.journey.ShariaBoardRuleSet;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Loads immutable versioned Sharia board rule definitions from sharia/sharia-board-rules.json.
 */
@Component
public class ResourceShariaRuleCatalog implements ShariaBoardRuleCatalog {

    private final Map<String, ShariaBoardRuleSet> rulesByVersion;

    public ResourceShariaRuleCatalog(ObjectMapper objectMapper) {
        this.rulesByVersion = loadCatalog(objectMapper);
    }

    @Override
    public Optional<ShariaBoardRuleSet> findByVersion(String ruleVersion) {
        if (ruleVersion == null || ruleVersion.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(rulesByVersion.get(ruleVersion));
    }

    private static Map<String, ShariaBoardRuleSet> loadCatalog(ObjectMapper objectMapper) {
        ClassPathResource resource = new ClassPathResource("sharia/sharia-board-rules.json");
        try (InputStream in = resource.getInputStream()) {
            JsonNode root = objectMapper.readTree(in);
            Map<String, ShariaBoardRuleSet> loaded = new HashMap<>();
            for (JsonNode node : root.path("rules")) {
                ShariaBoardRuleSet ruleSet = new ShariaBoardRuleSet(
                    node.path("ruleVersion").asText(),
                    node.path("contractType").asText(),
                    ShariaBoardRuleSet.BoardApprovalStatus.valueOf(node.path("boardApprovalStatus").asText()),
                    node.path("approvedBy").asText(),
                    Instant.parse(node.path("effectiveFrom").asText()),
                    node.path("maxMarkupBps").asInt(),
                    readStringSet(node.path("allowedAssetCategories")),
                    readStringSet(node.path("prohibitedKeywords")),
                    node.path("requireSupplierOwnershipBeforeSale").asBoolean(),
                    node.path("requireFixedNonCompoundingPrice").asBoolean(),
                    node.path("requireHumanSignature").asBoolean()
                );
                loaded.put(ruleSet.ruleVersion(), ruleSet);
            }
            return Map.copyOf(loaded);
        } catch (IOException ex) {
            throw new IllegalStateException("Unable to load sharia/sharia-board-rules.json", ex);
        }
    }

    private static Set<String> readStringSet(JsonNode arrayNode) {
        Set<String> values = new HashSet<>();
        for (JsonNode item : arrayNode) {
            values.add(item.asText());
        }
        return Set.copyOf(values);
    }
}
