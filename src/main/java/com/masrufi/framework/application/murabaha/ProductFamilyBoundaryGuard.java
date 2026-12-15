package com.masrufi.framework.application.murabaha;

import com.masrufi.framework.domain.murabaha.journey.ProductFamilyBoundaryViolationException;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.util.Locale;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Zero-I/O fail-closed guard enforcing the MSF product-family boundary on HTTP headers,
 * CloudEvents/Kafka outbox dispatches, outbound HTTP URIs, and Murabaha API route prefixes.
 */
@Component
public class ProductFamilyBoundaryGuard {

    public static final String PRODUCT_FAMILY_HEADER = "X-Masrufi-Product-Family";

    private static final String METRIC_CHECKS = "msf.product_family_boundary.checks";
    private static final String METRIC_VIOLATIONS = "msf.product_family_boundary.violations";

    private final ProductFamilyBoundaryProperties properties;
    private final MeterRegistry meterRegistry;

    public ProductFamilyBoundaryGuard() {
        this(new ProductFamilyBoundaryProperties(), (MeterRegistry) null);
    }

    public ProductFamilyBoundaryGuard(ProductFamilyBoundaryProperties properties) {
        this(properties, (MeterRegistry) null);
    }

    @Autowired
    public ProductFamilyBoundaryGuard(
        ObjectProvider<ProductFamilyBoundaryProperties> propertiesProvider,
        ObjectProvider<MeterRegistry> meterRegistryProvider
    ) {
        this(
            propertiesProvider != null
                ? propertiesProvider.getIfAvailable(ProductFamilyBoundaryProperties::new)
                : new ProductFamilyBoundaryProperties(),
            meterRegistryProvider != null ? meterRegistryProvider.getIfAvailable() : null
        );
    }

    public ProductFamilyBoundaryGuard(
        ProductFamilyBoundaryProperties properties,
        MeterRegistry meterRegistry
    ) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.meterRegistry = meterRegistry;
    }

    public boolean isEnabled() {
        return properties.isEnabled();
    }

    public String familyCode() {
        return properties.getFamilyCode();
    }

    public String allowedApiPrefix() {
        return properties.getAllowedApiPrefix();
    }

    public boolean isAllowedDeclaredFamily(String declaredFamily) {
        if (!properties.isEnabled() || declaredFamily == null || declaredFamily.isBlank()) {
            return true;
        }
        return properties.getFamilyCode().equals(declaredFamily.trim());
    }

    public void assertDeclaredFamilyAllowed(String declaredFamily, String requestPath) {
        if (!properties.isEnabled()) {
            return;
        }
        recordCheck("inbound_header");
        if (!isAllowedDeclaredFamily(declaredFamily)) {
            recordViolation("inbound_header");
            throw new ProductFamilyBoundaryViolationException(
                "inbound_header",
                "Cross-family request rejected: declared " + PRODUCT_FAMILY_HEADER + "="
                    + declaredFamily.trim() + " on " + requestPath
                    + " (expected " + properties.getFamilyCode() + ")"
            );
        }
    }

    public void assertOutboxEventAllowed(MurabahaOutboxEvent event) {
        Objects.requireNonNull(event, "event must not be null");
        if (!properties.isEnabled()) {
            return;
        }
        recordCheck("outbox_event");
        if (!properties.getAllowedTopic().equals(event.topic())) {
            recordViolation("outbox_event");
            throw new ProductFamilyBoundaryViolationException(
                "outbox_event",
                "Cross-family Kafka topic rejected: " + event.topic()
                    + " (expected " + properties.getAllowedTopic() + ")"
            );
        }
        if (!event.ceType().startsWith(properties.getAllowedCeTypePrefix())) {
            recordViolation("outbox_event");
            throw new ProductFamilyBoundaryViolationException(
                "outbox_event",
                "Cross-family CloudEvent type rejected: " + event.ceType()
                    + " (expected prefix " + properties.getAllowedCeTypePrefix() + ")"
            );
        }
        if (!event.ceSource().startsWith(properties.getAllowedCeSourcePrefix())) {
            recordViolation("outbox_event");
            throw new ProductFamilyBoundaryViolationException(
                "outbox_event",
                "Cross-family CloudEvent source rejected: " + event.ceSource()
                    + " (expected prefix " + properties.getAllowedCeSourcePrefix() + ")"
            );
        }
    }

    public void assertOutboundUriAllowed(URI uri) {
        Objects.requireNonNull(uri, "uri must not be null");
        if (!properties.isEnabled()) {
            return;
        }
        recordCheck("outbound_http");
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (scheme == null || host == null || host.isBlank()
            || (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme))) {
            recordViolation("outbound_http");
            throw new ProductFamilyBoundaryViolationException(
                "outbound_http",
                "Outbound URI rejected outside MSF family boundary: " + uri
            );
        }
        String normalizedHost = host.toLowerCase(Locale.ROOT);
        if (!properties.getAllowedOutboundHosts().contains(normalizedHost)) {
            recordViolation("outbound_http");
            throw new ProductFamilyBoundaryViolationException(
                "outbound_http",
                "Cross-family outbound HTTP call rejected to host: " + normalizedHost
            );
        }
    }

    public void assertMurabahaMappingAllowed(String pattern) {
        if (!properties.isEnabled()) {
            return;
        }
        recordCheck("api_mapping");
        if (pattern == null || !pattern.startsWith(properties.getAllowedApiPrefix())) {
            recordViolation("api_mapping");
            throw new ProductFamilyBoundaryViolationException(
                "api_mapping",
                "Murabaha endpoint mapping escaped " + properties.getAllowedApiPrefix() + ": " + pattern
            );
        }
    }

    private void recordCheck(String vector) {
        if (meterRegistry != null) {
            meterRegistry.counter(METRIC_CHECKS, "family", properties.getFamilyCode(), "vector", vector)
                .increment();
        }
    }

    private void recordViolation(String vector) {
        if (meterRegistry != null) {
            meterRegistry.counter(METRIC_VIOLATIONS, "family", properties.getFamilyCode(), "vector", vector)
                .increment();
        }
    }
}
