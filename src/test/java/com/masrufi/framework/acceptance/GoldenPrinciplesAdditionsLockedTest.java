package com.masrufi.framework.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Locked acceptance test for MasruFi_Framework Golden Principles Additions
 * (RULE-DB-14 applicability, RULE-DB-07 addendum, RULE-SEC-10, RULE-SEC-11, RULE-K8S-01).
 */
class GoldenPrinciplesAdditionsLockedTest {

    private static final Pattern SESSION_STATE_BAN = Pattern.compile(
            "(?i)\\b(SET\\s+LOCAL\\s+app\\.|LISTEN\\s+[a-z_]|NOTIFY\\s+[a-z_]|pg_advisory_lock\\s*\\()");

    @Test
    void ruleDb14AndSec11ApplicabilityAdrAndRoleSplitAreRecorded() throws IOException {
        Path root = Path.of("").toAbsolutePath();
        String adrs = concatMatching(root.resolve("docs/adr"), ".md");
        assertThat(adrs)
                .as("RULE-DB-14/SEC-11: applicability ADR under docs/adr/ must record single-institution scope")
                .contains("RULE-DB-14")
                .contains("RULE-SEC-11");
        assertThat(adrs.toUpperCase(Locale.ROOT))
                .contains("FORCE ROW LEVEL SECURITY")
                .contains("NOSUPERUSER")
                .contains("NOBYPASSRLS");

        String migrations = concatMatching(root.resolve("src/main/resources/db/migration"), ".sql");
        assertThat(migrations.toUpperCase(Locale.ROOT))
                .as("RULE-DB-14: DDL/DML role separation with NOSUPERUSER and NOBYPASSRLS must exist in migrations")
                .contains("NOSUPERUSER")
                .contains("NOBYPASSRLS");
    }

    @Test
    void ruleDb07AddendumPoolingAndTlsVerifyFullAreEnforced() throws IOException {
        Path root = Path.of("").toAbsolutePath();
        String props = readIfPresent(root.resolve("src/main/resources/application.properties"));
        String compose = readIfPresent(root.resolve("docker-compose.yml"));
        String deploy = concatMatching(root.resolve("deploy"), ".ini")
                + "\n" + concatMatching(root.resolve("deploy"), ".yml")
                + "\n" + concatMatching(root.resolve("deploy"), ".yaml");
        String combined = props + "\n" + compose + "\n" + deploy;

        assertThat(combined)
                .as("RULE-DB-07 addendum: PostgreSQL TLS verify-full must be enforced")
                .contains("verify-full");
        assertThat(combined)
                .as("RULE-DB-07 addendum: PgBouncer pool_mode = transaction must be configured")
                .contains("pool_mode");
        boolean preparedCompat = combined.contains("prepareThreshold=0")
                || combined.contains("max_prepared_statements");
        assertThat(preparedCompat)
                .as("RULE-DB-07 addendum: prepareThreshold=0 or max_prepared_statements required")
                .isTrue();

        String javaSrc = concatMatching(root.resolve("src/main/java"), ".java");
        assertThat(SESSION_STATE_BAN.matcher(javaSrc).find())
                .as("RULE-DB-07 addendum: runtime code must not use session SET/LISTEN/NOTIFY/advisory lock")
                .isFalse();
    }

    @Test
    void ruleSec10ComplianceAuditAndRuleSec11TenantGuardAreActive() throws IOException {
        Path root = Path.of("").toAbsolutePath();
        String migrations = concatMatching(root.resolve("src/main/resources/db/migration"), ".sql");
        String javaSrc = concatMatching(root.resolve("src/main/java"), ".java");
        String combinedLower = (migrations + "\n" + javaSrc).toLowerCase(Locale.ROOT);

        boolean complianceAuditEnabled = combinedLower.contains("pgaudit")
                || combinedLower.contains("entitylisteners")
                || combinedLower.contains("prepersist");
        assertThat(complianceAuditEnabled)
                .as("RULE-SEC-10: pgAudit extension or JPA ORM compliance audit hook required")
                .isTrue();

        String filterSrc = readIfPresent(root.resolve(
                "src/main/java/com/masrufi/framework/infrastructure/security/"
                        + "Fapi2AuthenticationFilter.java"));
        assertThat(filterSrc)
                .as("RULE-SEC-11: Fapi2AuthenticationFilter must fail closed on unsolicited/malformed X-Tenant-Id")
                .contains("X-Tenant-Id")
                .contains("FORBIDDEN");
        assertThat(filterSrc)
                .as("RULE-SEC-11: Fapi2AuthenticationFilter must clear context in finally")
                .contains("finally");
    }

    @Test
    void ruleK8s01DistrolessRuntimeAndHardenedKubernetesManifestsApply() throws IOException {
        Path root = Path.of("").toAbsolutePath();
        String dockerfile = readIfPresent(root.resolve("Dockerfile"));
        assertThat(dockerfile)
                .as("RULE-K8S-01: Dockerfile runtime stage must use digest-pinned distroless Java 25 nonroot")
                .contains("gcr.io/distroless/java25-debian13:nonroot@sha256:")
                .contains("USER nonroot:nonroot");

        String k8sYaml = concatMatching(root.resolve("docs/deployment/kubernetes"), ".yaml");
        String serviceYaml = readIfPresent(root.resolve("docs/deployment/kubernetes/service.yaml"));
        assertThat(k8sYaml)
                .as("RULE-K8S-01: K8s manifests must target masrufi-framework with restricted Pod Security and no legacy PSP/ServiceMonitor")
                .contains("name: masrufi-framework")
                .contains("pod-security.kubernetes.io/enforce: restricted")
                .contains("automountServiceAccountToken: false")
                .contains("readOnlyRootFilesystem: true")
                .contains("postgres:17.11-alpine@sha256:")
                .contains("redis:8.6.9-alpine@sha256:")
                .contains("sleep:")
                .contains("DATABASE_USERNAME")
                .contains("DATABASE_PASSWORD")
                .doesNotContain("PodSecurityPolicy")
                .doesNotContain("monitoring.coreos.com/v1")
                .doesNotContain("loan-management-system")
                .doesNotContain("kubernetes.io/arch: amd64")
                .doesNotContain("-XX:+UseBiasedLocking");
        assertThat(serviceYaml)
                .as("RULE-K8S-01: Public Ingress must not expose /actuator endpoints")
                .doesNotContain("path: /actuator");
    }

    private static String readIfPresent(Path path) throws IOException {
        return Files.isRegularFile(path) ? Files.readString(path, StandardCharsets.UTF_8) : "";
    }

    private static String concatMatching(Path dir, String suffix) throws IOException {
        if (!Files.isDirectory(dir)) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        try (Stream<Path> walk = Files.walk(dir)) {
            List<Path> paths = walk.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(suffix))
                    .sorted()
                    .toList();
            for (Path p : paths) {
                sb.append(Files.readString(p, StandardCharsets.UTF_8)).append('\n');
            }
        }
        return sb.toString();
    }
}
