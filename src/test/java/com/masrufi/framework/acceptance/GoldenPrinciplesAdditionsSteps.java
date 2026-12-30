package com.masrufi.framework.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.masrufi.framework.infrastructure.persistence.audit.ComplianceAuditEntityListener;
import com.masrufi.framework.infrastructure.persistence.murabaha.MurabahaFinancingCaseJpaEntity;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import jakarta.persistence.EntityListeners;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Live Cucumber acceptance steps for 07_golden_principles_additions.feature
 * (RULE-DB-14, RULE-DB-07 addendum, RULE-SEC-10, RULE-SEC-11, RULE-K8S-01).
 */
public class GoldenPrinciplesAdditionsSteps {

    private final MsfScenarioState state;
    private final JdbcTemplate jdbcTemplate;

    private Path repoRoot;
    private HttpResponse<String> tenantGuardResponse;
    private List<Map<String, Object>> governanceControls;

    public GoldenPrinciplesAdditionsSteps(MsfScenarioState state, JdbcTemplate jdbcTemplate) {
        this.state = Objects.requireNonNull(state);
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate);
    }

    @Given("^docs/adr/, Flyway migrations, datasource/PgBouncer config, and Fapi2AuthenticationFilter$")
    public void governanceArtifactsExist() {
        this.repoRoot = Path.of("").toAbsolutePath();
        assertThat(Files.isRegularFile(repoRoot.resolve("docs/adr/ADR-RULE-DB-14-TENANCY-APPLICABILITY.md"))).isTrue();
        assertThat(Files.isRegularFile(repoRoot.resolve("src/main/resources/db/migration/V10__governance_roles_and_pgaudit.sql"))).isTrue();
        assertThat(Files.isRegularFile(repoRoot.resolve("deploy/pgbouncer.ini"))).isTrue();
        assertThat(Files.isRegularFile(repoRoot.resolve("deploy/postgres/init-roles-and-pgaudit.sql"))).isTrue();
        assertThat(Files.isRegularFile(repoRoot.resolve("Dockerfile"))).isTrue();
        assertThat(Files.isRegularFile(repoRoot.resolve(
            "src/main/java/com/masrufi/framework/infrastructure/security/Fapi2AuthenticationFilter.java"
        ))).isTrue();
    }

    @When("governance checks execute")
    public void governanceChecksExecute() throws Exception {
        this.governanceControls = jdbcTemplate.queryForList(
            "SELECT control_id, rule_id, enforced FROM msf_governance_db_controls ORDER BY control_id"
        );
        HttpRequest req = HttpRequest.newBuilder(
                URI.create(state.baseUrl() + "/api/v1/msf/murabaha/requests/CASE-TENANT-GUARD-PROBE")
            )
            .header("X-Tenant-Id", "unsolicited-tenant-id")
            .header("X-FAPI-Interaction-ID", UUID.randomUUID().toString())
            .GET()
            .build();
        this.tenantGuardResponse = HttpClient.newHttpClient().send(req, HttpResponse.BodyHandlers.ofString());
    }

    @Then("^RULE-DB-14/SEC-11 ADR, NOSUPERUSER NOBYPASSRLS, verify-full, prepareThreshold=0, pool_mode=transaction, pgAudit/JPA audit, and 403 X-Tenant-Id guard with finally cleanup apply$")
    public void allGoldenPrinciplesAdditionsApply() throws IOException {
        String adr = Files.readString(repoRoot.resolve("docs/adr/ADR-RULE-DB-14-TENANCY-APPLICABILITY.md"), StandardCharsets.UTF_8);
        String migration = Files.readString(repoRoot.resolve("src/main/resources/db/migration/V10__governance_roles_and_pgaudit.sql"), StandardCharsets.UTF_8);
        String pgInit = Files.readString(repoRoot.resolve("deploy/postgres/init-roles-and-pgaudit.sql"), StandardCharsets.UTF_8);
        String pgbouncer = Files.readString(repoRoot.resolve("deploy/pgbouncer.ini"), StandardCharsets.UTF_8);
        String appProps = Files.readString(repoRoot.resolve("src/main/resources/application.properties"), StandardCharsets.UTF_8);
        String dockerfile = Files.readString(repoRoot.resolve("Dockerfile"), StandardCharsets.UTF_8);
        String filterSrc = Files.readString(repoRoot.resolve(
            "src/main/java/com/masrufi/framework/infrastructure/security/Fapi2AuthenticationFilter.java"
        ), StandardCharsets.UTF_8);

        assertThat(adr).contains("RULE-DB-14").contains("RULE-SEC-11").contains("FORCE ROW LEVEL SECURITY");
        assertThat(migration).contains("NOSUPERUSER").contains("NOBYPASSRLS").contains("pgaudit");
        assertThat(pgInit).contains("NOSUPERUSER").contains("NOBYPASSRLS").contains("pgaudit");
        assertThat(pgbouncer).contains("pool_mode = transaction").contains("server_tls_sslmode = verify-full");
        assertThat(appProps).contains("sslmode=verify-full").contains("prepareThreshold=0");
        assertThat(dockerfile).contains("gcr.io/distroless/java25-debian13:nonroot@sha256:");
        assertThat(filterSrc).contains("X-Tenant-Id").contains("finally").contains("SecurityContextHolder.clearContext()");

        String k8sDeployment = Files.readString(repoRoot.resolve("docs/deployment/kubernetes/deployment.yaml"), StandardCharsets.UTF_8);
        String k8sNamespace = Files.readString(repoRoot.resolve("docs/deployment/kubernetes/namespace.yaml"), StandardCharsets.UTF_8);
        assertThat(k8sDeployment)
            .contains("postgres:17.11-alpine@sha256:")
            .contains("redis:8.6.9-alpine@sha256:")
            .contains("automountServiceAccountToken: false")
            .doesNotContain("kubernetes.io/arch: amd64");
        assertThat(k8sNamespace)
            .contains("pod-security.kubernetes.io/enforce: restricted")
            .doesNotContain("PodSecurityPolicy");

        EntityListeners listeners = MurabahaFinancingCaseJpaEntity.class.getAnnotation(EntityListeners.class);
        assertThat(listeners).isNotNull();
        assertThat(List.of(listeners.value())).contains(ComplianceAuditEntityListener.class);

        assertThat(governanceControls).hasSizeGreaterThanOrEqualTo(2);
        assertThat(governanceControls.stream().map(r -> String.valueOf(r.get("control_id"))).toList())
            .contains("db-role-split", "pgaudit-compliance");

        assertThat(tenantGuardResponse.statusCode()).isEqualTo(403);
        assertThat(tenantGuardResponse.body()).contains("unsolicited_tenant_header");
    }
}
