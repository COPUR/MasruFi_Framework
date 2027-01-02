package com.masrufi.framework.infrastructure.health;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Objects;
import java.util.function.Function;

/**
 * Self-contained container health probe for shell-free distroless Java 25 runtimes.
 * Invoked via {@code java -jar /app/app.jar --healthcheck} without curl/wget or a shell.
 */
public final class ContainerHealthProbe {

    public static final String DEFAULT_PORT = "8080";
    public static final String DEFAULT_HEALTH_PATH = "/actuator/health";
    private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(3);

    private ContainerHealthProbe() {}

    public static int resolvePort(String rawPort) {
        String candidate = (rawPort == null || rawPort.isBlank()) ? DEFAULT_PORT : rawPort.trim();
        int port;
        try {
            port = Integer.parseInt(candidate);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("PORT must be a valid integer between 1 and 65535", ex);
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("PORT must be between 1 and 65535");
        }
        return port;
    }

    public static String resolveHealthPath(String rawPath) {
        String candidate = (rawPath == null || rawPath.isBlank()) ? DEFAULT_HEALTH_PATH : rawPath.trim();
        if (!candidate.startsWith("/")
            || candidate.contains("..")
            || candidate.contains("://")
            || candidate.contains("@")
            || candidate.contains("?")
            || candidate.contains("#")) {
            throw new IllegalArgumentException("HEALTHCHECK_PATH must be a safe absolute path");
        }
        for (int i = 0; i < candidate.length(); i++) {
            char c = candidate.charAt(i);
            if (Character.isISOControl(c) || Character.isWhitespace(c)) {
                throw new IllegalArgumentException("HEALTHCHECK_PATH must not contain control or whitespace chars");
            }
        }
        return candidate;
    }

    public static URI buildLoopbackUri(int port, String healthPath) {
        int validatedPort = resolvePort(Integer.toString(port));
        String validatedPath = resolveHealthPath(healthPath);
        String loopbackHost = InetAddress.getLoopbackAddress().getHostAddress();
        return URI.create("http://" + loopbackHost + ":" + validatedPort + validatedPath);
    }

    public static int probe(URI uri) {
        Objects.requireNonNull(uri, "uri must not be null");
        try {
            HttpClient client = HttpClient.newBuilder()
                .connectTimeout(PROBE_TIMEOUT)
                .build();
            HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(PROBE_TIMEOUT)
                .GET()
                .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            return (response.statusCode() == 200
                && response.body() != null
                && response.body().contains("\"UP\""))
                ? 0
                : 1;
        } catch (Exception ex) {
            return 1;
        }
    }

    public static int probeFromEnvironment(Function<String, String> envLookup) {
        Objects.requireNonNull(envLookup, "envLookup must not be null");
        try {
            int port = resolvePort(envLookup.apply("PORT"));
            String path = resolveHealthPath(envLookup.apply("HEALTHCHECK_PATH"));
            return probe(buildLoopbackUri(port, path));
        } catch (IllegalArgumentException ex) {
            return 1;
        }
    }

    public static int probeFromSystemEnvironment() {
        return probeFromEnvironment(System::getenv);
    }
}
