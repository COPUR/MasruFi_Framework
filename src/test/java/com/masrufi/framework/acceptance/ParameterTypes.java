package com.masrufi.framework.acceptance;

import io.cucumber.java.ParameterType;

/**
 * Shared v1.1 Cucumber parameter types preserving declarative business wording across MVP and ADM suites.
 */
public class ParameterTypes {

    public record MoneyAmount(String amount, String currency) {}

    @ParameterType("\\d+(?:\\.\\d+)? (?:AED|TRY)")
    public MoneyAmount money(String raw) {
        String[] parts = raw.split(" ", 2);
        return new MoneyAmount(parts[0], parts[1]);
    }

    @ParameterType("accepted|forbidden|rejected as a conflict|rejected|unauthenticated|declined")
    public String outcome(String raw) {
        return raw;
    }

    @ParameterType("consent|payment|transfer|loan|case|wallet|mandate|Sharia rule catalogue|main video")
    public String entity(String raw) {
        return raw;
    }

    @ParameterType("customer|shopper|driver")
    public String role(String raw) {
        return raw;
    }

    @ParameterType("requests|has requested")
    public String requests(String raw) {
        return raw;
    }

    @ParameterType("is prepared|has been prepared")
    public String isPrepared(String raw) {
        return raw;
    }

    @ParameterType("signs|has signed")
    public String signs(String raw) {
        return raw;
    }

    @ParameterType("pays|has paid")
    public String pays(String raw) {
        return raw;
    }

    @ParameterType("an|no")
    public String presence(String raw) {
        return raw;
    }
}
