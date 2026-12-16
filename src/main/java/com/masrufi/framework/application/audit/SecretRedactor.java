package com.masrufi.framework.application.audit;

import java.util.regex.Pattern;

/**
 * Bounded, stateless secret redaction and log-injection sanitization helper.
 * Strips JWT/DPoP credentials, PEM private keys, and key=value secrets before data crosses
 * logs, audit records, outbox events, or HTTP Problem Details responses.
 */
public final class SecretRedactor {

    public static final int MAX_INPUT_LENGTH = 16_384;

    private static final Pattern PEM_PRIVATE_KEY = Pattern.compile(
        "-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z0-9 ]*PRIVATE KEY-----"
    );
    private static final Pattern PEM_ORPHAN_HEADER = Pattern.compile(
        "-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----"
    );
    private static final Pattern AUTH_SCHEME_TOKEN = Pattern.compile(
        "(?i)\\b(Bearer|DPoP)\\s+[A-Za-z0-9._~+/=-]{8,}"
    );
    private static final Pattern COMPACT_JWT = Pattern.compile(
        "\\beyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{4,}(?:\\.[A-Za-z0-9_-]*)?"
    );
    private static final Pattern SECRET_KEY_VALUE = Pattern.compile(
        "(?i)\\b(password|secret|client_secret|clientSecret|private_key|privateKey|"
            + "api_key|apiKey|access_token|accessToken|signing_key|signingKey|database_password)\\b"
            + "\\s*([:=])\\s*(\"[^\"]*\"|'[^']*'|[^\\s,;}\\]]+)"
    );

    private SecretRedactor() {}

    public static String redact(String value) {
        if (value == null || value.isEmpty()) {
            return value;
        }
        String bounded = value.length() > MAX_INPUT_LENGTH
            ? value.substring(0, MAX_INPUT_LENGTH)
            : value;
        String scrubbed = PEM_PRIVATE_KEY.matcher(bounded).replaceAll("[REDACTED_PRIVATE_KEY]");
        scrubbed = PEM_ORPHAN_HEADER.matcher(scrubbed).replaceAll("[REDACTED_PRIVATE_KEY]");
        scrubbed = AUTH_SCHEME_TOKEN.matcher(scrubbed).replaceAll("$1 [REDACTED]");
        scrubbed = COMPACT_JWT.matcher(scrubbed).replaceAll("[REDACTED_JWT]");
        return SECRET_KEY_VALUE.matcher(scrubbed).replaceAll("$1$2[REDACTED]");
    }

    public static String sanitizeAndRedact(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        String redacted = redact(value);
        int limit = Math.min(redacted.length(), maxLength);
        StringBuilder cleaned = new StringBuilder(limit);
        for (int i = 0; i < limit; i++) {
            char c = redacted.charAt(i);
            cleaned.append(Character.isISOControl(c) ? '_' : c);
        }
        return cleaned.toString().trim();
    }
}
