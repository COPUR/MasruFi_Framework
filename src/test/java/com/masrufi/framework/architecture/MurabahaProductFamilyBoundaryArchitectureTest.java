package com.masrufi.framework.architecture;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.type.AnnotationMetadata;
import org.springframework.core.type.classreading.CachingMetadataReaderFactory;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Architectural boundary guard verifying at both bytecode/source and Spring MVC wiring level
 * that MSF Murabaha modules never depend on foreign product families or outbound HTTP clients,
 * never leak routes outside {@code /api/v1/msf}, and confine Kafka publishing to messaging adapters.
 */
@SpringBootTest
class MurabahaProductFamilyBoundaryArchitectureTest {

    private static final Path MAIN_JAVA_ROOT = Path.of("src/main/java/com/masrufi/framework");
    private static final Pattern IMPORT_PATTERN = Pattern.compile("^import\\s+([^;]+);", Pattern.MULTILINE);
    private static final List<String> FOREIGN_FAMILY_TOKENS = List.of(
        ".opf.", ".cbdc.", ".den.", ".elms.", ".lend.", ".evpnc.", ".ev_pnc.", ".consent."
    );
    private static final List<String> OUTBOUND_HTTP_CLIENTS = List.of(
        "java.net.http.HttpClient",
        "org.springframework.web.client.RestTemplate",
        "org.springframework.web.client.RestClient",
        "org.springframework.web.reactive.function.client.WebClient"
    );

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    @Test
    void murabahaDomainApplicationAndApiStayIsolatedFromForeignFamiliesAndOutboundHttp() throws IOException {
        List<Path> javaFiles;
        try (Stream<Path> walk = Files.walk(MAIN_JAVA_ROOT)) {
            javaFiles = walk.filter(Files::isRegularFile)
                .filter(p -> p.toString().endsWith(".java"))
                .toList();
        }
        assertFalse(javaFiles.isEmpty(), "Expected main Java sources under " + MAIN_JAVA_ROOT);

        List<String> violations = new ArrayList<>();
        for (Path file : javaFiles) {
            String rel = MAIN_JAVA_ROOT.relativize(file).toString().replace('\\', '/');
            String source = Files.readString(file, StandardCharsets.UTF_8);
            List<String> imports = extractImports(source);

            for (String imp : imports) {
                for (String foreign : FOREIGN_FAMILY_TOKENS) {
                    if (imp.contains(foreign)) {
                        violations.add(rel + " imports foreign product family: " + imp);
                    }
                }
                if (rel.startsWith("domain/murabaha/")
                    && (imp.startsWith("com.masrufi.framework.infrastructure.")
                        || imp.startsWith("com.masrufi.framework.api.")
                        || imp.startsWith("org.springframework.web."))) {
                    violations.add(rel + " violates domain isolation via import: " + imp);
                }
                if ((rel.startsWith("domain/murabaha/")
                        || rel.startsWith("application/murabaha/")
                        || rel.startsWith("api/murabaha/"))
                    && OUTBOUND_HTTP_CLIENTS.stream().anyMatch(imp::startsWith)) {
                    violations.add(rel + " imports forbidden outbound HTTP client: " + imp);
                }
                if (imp.startsWith("org.springframework.kafka.core.KafkaTemplate")
                    && !rel.startsWith("infrastructure/messaging/")) {
                    violations.add(rel + " uses KafkaTemplate outside infrastructure/messaging: " + imp);
                }
            }
        }
        assertTrue(violations.isEmpty(), "Product-family architecture violations: " + violations);
    }

    @Test
    void murabahaControllersAndLiveMappingsStayBoundedUnderApiV1Msf() throws IOException {
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        CachingMetadataReaderFactory readerFactory = new CachingMetadataReaderFactory(resolver);
        Resource[] resources = resolver.getResources("classpath*:com/masrufi/framework/api/murabaha/*.class");
        assertTrue(resources.length > 0, "Expected compiled murabaha API classes");

        for (Resource resource : resources) {
            MetadataReader reader = readerFactory.getMetadataReader(resource);
            AnnotationMetadata annotations = reader.getAnnotationMetadata();
            if (!annotations.hasAnnotation(RestController.class.getName())) {
                continue;
            }
            Map<String, Object> mappingAttrs = annotations.getAnnotationAttributes(RequestMapping.class.getName());
            String[] paths = mappingAttrs == null ? new String[0] : (String[]) mappingAttrs.get("value");
            assertTrue(paths != null && paths.length > 0,
                "Murabaha RestController must declare @RequestMapping: " + reader.getClassMetadata().getClassName());
            for (String path : paths) {
                assertTrue(path.startsWith("/api/v1/msf"),
                    "Murabaha RestController mapping escaped /api/v1/msf: " + path);
            }
        }

        List<String> foreignMappings = new ArrayList<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : handlerMapping.getHandlerMethods().entrySet()) {
            String pkg = entry.getValue().getBeanType().getPackageName();
            if (!pkg.contains(".murabaha")) {
                continue;
            }
            for (String pattern : entry.getKey().getPatternValues()) {
                if (!pattern.startsWith("/api/v1/msf")) {
                    foreignMappings.add(entry.getValue().getBeanType().getSimpleName() + ":" + pattern);
                }
            }
        }
        assertTrue(foreignMappings.isEmpty(), "Live Murabaha handler mappings escaped /api/v1/msf: " + foreignMappings);
    }

    private static List<String> extractImports(String source) {
        List<String> imports = new ArrayList<>();
        Matcher matcher = IMPORT_PATTERN.matcher(source);
        while (matcher.find()) {
            imports.add(matcher.group(1).trim());
        }
        return imports;
    }
}
