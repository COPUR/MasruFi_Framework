package com.masrufi.framework.docs;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Verifies relative markdown links in the architecture and operational documentation
 * touched by PR #1 resolve to existing repository files or directories.
 */
class DocsLinkIntegrityTest {

    private static final Pattern MARKDOWN_LINK = Pattern.compile("\\[[^\\]]*\\]\\(([^)#\\s]+)(?:#[^)]*)?\\)");

    private static final List<String> GOVERNED_DOCS = List.of(
        "docs/API-Documentation.md",
        "docs/CI_CD_VALIDATION_REPORT.md",
        "docs/DEPLOYMENT.md",
        "docs/DOCKER_ARCHITECTURE.md",
        "docs/DOCUMENTATION_INDEX.md",
        "docs/DOCUMENTATION_UPDATE_SUMMARY.md",
        "docs/HELM_CHART_CONFIGURATION_GUIDE.md",
        "docs/JAVA_21_TRAINING_GUIDE.md",
        "docs/LOAD_TESTING_MANUAL.md",
        "docs/OAuth2.1-Architecture-Guide.md",
        "docs/README.md",
        "docs/REPOSITORY_TRANSFORMATION_GUIDE.md",
        "docs/REQUIREMENTS_ANALYSIS_REPORT.md",
        "docs/SECURITY_TRANSFORMATION_GUIDE.md",
        "docs/application-architecture/Application-Architecture-Guide.md",
        "docs/architecture/overview/ARCHITECTURE_CATALOGUE.md",
        "docs/enterprise-governance/README.md",
        "docs/enterprise-governance/documentation/DIAGRAM_INDEX.md",
        "docs/enterprise-governance/documentation/README.md",
        "docs/enterprise-governance/observability-audit/OBSERVABILITY_AND_AUDIT_GUIDE.md",
        "docs/guides/README-Enhanced-Enterprise.md",
        "docs/guides/README-GRAALVM.md",
        "docs/infrastructure-architecture/Infrastructure-Architecture-Guide.md",
        "docs/security-architecture/Security-Architecture-Overview.md",
        "docs/technology-architecture/README.md",
        "docs/technology-architecture/monitoring/README.md",
        "docs/technology-architecture/observability/OBSERVABILITY_INDEX.md"
    );

    @Test
    void allRelativeLinksInGovernedDocsResolveToExistingTargets() throws IOException {
        Path repoRoot = Path.of("").toAbsolutePath().normalize();
        List<String> broken = new ArrayList<>();

        for (String docRel : GOVERNED_DOCS) {
            Path docPath = repoRoot.resolve(docRel);
            assertTrue(Files.exists(docPath), "Missing governed doc: " + docRel);
            String content = Files.readString(docPath, StandardCharsets.UTF_8);
            Matcher matcher = MARKDOWN_LINK.matcher(content);
            while (matcher.find()) {
                String rawTarget = matcher.group(1);
                if (rawTarget.startsWith("http://")
                    || rawTarget.startsWith("https://")
                    || rawTarget.startsWith("mailto:")) {
                    continue;
                }
                String decoded = URLDecoder.decode(rawTarget, StandardCharsets.UTF_8);
                Path resolved = docPath.getParent().resolve(decoded).normalize();
                if (!Files.exists(resolved)) {
                    broken.add(docRel + " -> " + rawTarget);
                }
            }
        }

        assertTrue(broken.isEmpty(), () -> "Broken relative links (" + broken.size() + "):\n" + String.join("\n", broken));
    }
}
