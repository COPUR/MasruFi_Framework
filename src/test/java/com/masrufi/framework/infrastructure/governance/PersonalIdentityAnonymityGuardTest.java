package com.masrufi.framework.infrastructure.governance;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Automated regression guard ensuring repository content remains free of personal names,
 * personal locations/timezones, personal profile links, and host filesystem paths,
 * and that the CVE baseline is never expired.
 */
class PersonalIdentityAnonymityGuardTest {

    private static final Set<String> SKIP_DIRS = Set.of(
        ".git",
        ".gradle",
        "build",
        "target",
        "sbom",
        "node_modules"
    );

    private static final Set<String> BINARY_EXTENSIONS = Set.of(
        ".png",
        ".jpg",
        ".jpeg",
        ".gif",
        ".ico",
        ".pdf",
        ".jar",
        ".class",
        ".zip",
        ".gz",
        ".tar",
        ".woff",
        ".woff2"
    );

    private static final List<NamedPattern> FORBIDDEN_PATTERNS = List.of(
        new NamedPattern(
            "personal_full_name",
            Pattern.compile("(?i)" + "a" + "li" + "\\s+" + "co" + "pur")
        ),
        new NamedPattern(
            "personal_handle",
            Pattern.compile("(?i)" + "a" + "li" + "co" + "pur")
        ),
        new NamedPattern(
            "personal_alias",
            Pattern.compile("\\b" + "A" + "li" + "Co\\b")
        ),
        new NamedPattern(
            "personal_first_name",
            Pattern.compile("\\b" + "A" + "li" + "(?:'s)?\\b")
        ),
        new NamedPattern(
            "personal_timezone_location",
            Pattern.compile("(?i)" + "As" + "ia" + "/" + "Du" + "bai")
        ),
        new NamedPattern(
            "host_user_path",
            Pattern.compile("(?:" + "/Us" + "ers/|" + "/ho" + "me/)[A-Za-z0-9._-]+")
        ),
        new NamedPattern(
            "personal_profile_handle",
            Pattern.compile("(?i)(?:" + "@co" + "pur\\b|" + "github\\.com/co" + "pur(?=[\\s)\\]\"']|$))")
        )
    );

    @Test
    void repositoryContentContainsNoPersonalIdentityOrHostPathReferences() throws IOException {
        Path repoRoot = Path.of("").toAbsolutePath().normalize();
        List<String> violations = new ArrayList<>();

        Files.walkFileTree(repoRoot, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (!dir.equals(repoRoot) && SKIP_DIRS.contains(dir.getFileName().toString())) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
                for (String ext : BINARY_EXTENSIONS) {
                    if (name.endsWith(ext)) {
                        return FileVisitResult.CONTINUE;
                    }
                }
                if (attrs.size() > 2_000_000L) {
                    return FileVisitResult.CONTINUE;
                }
                String rel = repoRoot.relativize(file).toString().replace('\\', '/');
                byte[] raw = Files.readAllBytes(file);
                if (containsNullByte(raw)) {
                    return FileVisitResult.CONTINUE;
                }
                String content = new String(raw, StandardCharsets.UTF_8);
                String[] lines = content.split("\\R", -1);
                for (int i = 0; i < lines.length; i++) {
                    String line = lines[i];
                    for (NamedPattern rule : FORBIDDEN_PATTERNS) {
                        if (rule.pattern().matcher(line).find()) {
                            violations.add(rel + ":" + (i + 1) + " [" + rule.name() + "]");
                        }
                    }
                }
                return FileVisitResult.CONTINUE;
            }
        });

        assertThat(violations)
            .as("Tracked repository content must not contain personal names, locations, profile handles, or host paths")
            .isEmpty();
    }

    @Test
    void cveBaselineIsActiveAndHasNoLegacyCriticalEntries() throws IOException {
        Path baselinePath = Path.of(".security/cve-baseline.json");
        assertThat(baselinePath).exists();

        JsonNode doc = new ObjectMapper().readTree(Files.readString(baselinePath, StandardCharsets.UTF_8));
        assertThat(doc.hasNonNull("expires")).isTrue();
        Instant expires = OffsetDateTime.parse(doc.get("expires").asText()).toInstant();
        assertThat(expires)
            .as(".security/cve-baseline.json must not be expired")
            .isAfter(Instant.now());
        assertThat(doc.path("entries").size())
            .as("All legacy CVE baseline debt entries must be cleared")
            .isZero();
    }

    @Test
    void dockerfilePinsAllBaseImagesRunsNonRootAndDeclaresHealthcheck() throws IOException {
        Path dockerfile = Path.of("Dockerfile");
        assertThat(dockerfile).exists();
        List<String> lines = Files.readAllLines(dockerfile, StandardCharsets.UTF_8);
        List<String> fromLines = lines.stream()
            .map(String::trim)
            .filter(line -> line.toUpperCase(Locale.ROOT).startsWith("FROM "))
            .toList();
        assertThat(fromLines).isNotEmpty();
        for (String fromLine : fromLines) {
            assertThat(fromLine)
                .as("Dockerfile FROM stage must pin image by immutable @sha256 digest: %s", fromLine)
                .contains("@sha256:");
        }
        String content = String.join("\n", lines);
        assertThat(content).contains("USER nonroot:nonroot");
        assertThat(content).contains("STOPSIGNAL SIGTERM");
        assertThat(content)
            .as("Dockerfile must declare HEALTHCHECK invoking --healthcheck (Trivy DS-0026)")
            .contains("HEALTHCHECK")
            .contains("--healthcheck");
    }

    @Test
    void kubernetesConfigMapParameterizesPortsAndAvoidsTrivySensitivePortKeys() throws IOException {
        Path configMap = Path.of("docs/deployment/kubernetes/configmap.yaml");
        assertThat(configMap).exists();
        String content = Files.readString(configMap, StandardCharsets.UTF_8);
        assertThat(content).contains("port: ${PORT:8000}");
        assertThat(content).contains("port: ${MANAGEMENT_SERVER_PORT:8080}");
        assertThat(content).doesNotContain("database.port:");
        assertThat(content).doesNotContain("redis.port:");
    }

    @Test
    void containerHealthProbeIsExtractedOutsideJacocoExcludedApplicationClass() {
        assertThat(
            org.springframework.util.ClassUtils.isPresent(
                "com.masrufi.framework.infrastructure.health.ContainerHealthProbe",
                getClass().getClassLoader()
            )
        )
            .as("Health probe logic must live in JaCoCo-measured ContainerHealthProbe class")
            .isTrue();
    }

    private static boolean containsNullByte(byte[] bytes) {
        int limit = Math.min(bytes.length, 4096);
        for (int i = 0; i < limit; i++) {
            if (bytes[i] == 0) {
                return true;
            }
        }
        return false;
    }

    private record NamedPattern(String name, Pattern pattern) {}
}
