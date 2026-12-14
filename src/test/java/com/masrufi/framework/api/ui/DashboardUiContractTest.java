package com.masrufi.framework.api.ui;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
class DashboardUiContractTest {

    private static final Pattern MSF_API_LITERAL = Pattern.compile("[\"`](/api/v1/msf/[^\"`?\\s]+)");

    @Autowired
    private MockMvc mockMvc;

    private final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory());

    @Test
    void dashboardHtmlIncludesResponsiveWcagLandmarksDarkLightThemesAndTouchTargets() throws Exception {
        MvcResult result = mockMvc.perform(get("/dashboard/"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
            .andExpect(content().string(containsString("href=\"#main-content\"")))
            .andExpect(content().string(containsString("<header")))
            .andExpect(content().string(containsString("<nav")))
            .andExpect(content().string(containsString("<main id=\"main-content\"")))
            .andExpect(content().string(containsString("<footer")))
            .andExpect(content().string(containsString("[data-theme=\"light\"]")))
            .andExpect(content().string(containsString("prefers-color-scheme")))
            .andExpect(content().string(containsString("id=\"themeToggleBtn\"")))
            .andExpect(content().string(containsString("@media (max-width: 640px)")))
            .andExpect(content().string(containsString("min-height: 44px")))
            .andReturn();

        String html = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(html.contains("<html lang=\"en\">"));
        assertTrue(html.contains(":focus-visible"));
    }

    @Test
    void dashboardHtmlDeclaresBusinessAndOperationalKpisWithOwnerAndSource() throws Exception {
        MvcResult result = mockMvc.perform(get("/dashboard/"))
            .andExpect(status().isOk())
            .andReturn();
        String html = result.getResponse().getContentAsString(StandardCharsets.UTF_8);

        List<String> requiredKpiIds = List.of(
            "id=\"refreshKpisBtn\"",
            "id=\"kpiApplications\"",
            "id=\"kpiShariaRule\"",
            "id=\"kpiSigningFunnel\"",
            "id=\"kpiPaymentPerformance\"",
            "id=\"kpiAvailability\"",
            "id=\"kpiLatencyMs\"",
            "id=\"kpiErrorRate\"",
            "id=\"kpiOutboxDepth\""
        );
        for (String kpiId : requiredKpiIds) {
            assertTrue(html.contains(kpiId), () -> "Expected KPI control/metric in dashboard HTML: " + kpiId);
        }
        assertTrue(html.contains("data-kpi-owner=\"business-architect\""), "Business KPIs must name business-architect owner");
        assertTrue(html.contains("data-kpi-owner=\"technology-architect\""), "Operational KPIs must name technology-architect owner");
        assertTrue(html.contains("data-kpi-source="), "KPIs must declare explicit data-kpi-source");

        List<String> preservedJourneyIds = List.of(
            "id=\"healthBadge\"",
            "id=\"operatorUser\"",
            "id=\"operatorPassword\"",
            "id=\"signInBtn\"",
            "id=\"runAgentFlowBtn\"",
            "id=\"mandateIdValue\"",
            "id=\"caseIdValue\"",
            "id=\"caseStatus\"",
            "id=\"scheduleTotalValue\"",
            "id=\"signerUser\"",
            "id=\"signerPassword\"",
            "id=\"signContractBtn\"",
            "id=\"generateScheduleBtn\"",
            "id=\"agentSignAttemptBtn\"",
            "id=\"preSignScheduleAttemptBtn\"",
            "id=\"revokeMandateBtn\"",
            "id=\"payInstalmentBtn\"",
            "id=\"settleEarlyBtn\"",
            "id=\"outboxList\"",
            "id=\"shariaAssetInput\"",
            "id=\"shariaRuleInput\"",
            "id=\"runShariaCheckBtn\""
        );
        for (String id : preservedJourneyIds) {
            assertTrue(html.contains(id), () -> "Must preserve locked journey selector: " + id);
        }
    }

    @Test
    void dashboardClientCallsOnlyOpenApi31RegisteredEndpoints() throws Exception {
        String appJs = Files.readString(Path.of("src/main/resources/static/dashboard/app.js"), StandardCharsets.UTF_8);
        JsonNode openApi = yamlMapper.readTree(
            Files.readString(Path.of("docs/contracts/openapi/msf-murabaha-v1.yaml"), StandardCharsets.UTF_8)
        );
        Set<String> specPaths = new HashSet<>();
        openApi.path("paths").fieldNames().forEachRemaining(specPaths::add);
        assertFalse(specPaths.isEmpty());

        Matcher matcher = MSF_API_LITERAL.matcher(appJs);
        int matched = 0;
        while (matcher.find()) {
            matched++;
            String normalized = matcher.group(1)
                .replace("${state.mandateId}", "{mandateId}")
                .replace("${mandate.mandateId}", "{mandateId}")
                .replace("${state.caseId}", "{caseId}")
                .replace("${created.caseId}", "{caseId}")
                .replace("${instNo}", "{installmentNumber}");
            assertTrue(
                specPaths.contains(normalized),
                () -> "Dashboard app.js calls undocumented / non-OpenAPI 3.1 endpoint: " + normalized
            );
        }
        assertTrue(matched >= 10, "Expected >=10 OpenAPI endpoint references in app.js");
    }
}
