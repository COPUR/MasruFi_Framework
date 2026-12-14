package com.masrufi.framework.infrastructure.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Twelve-Factor local authentication configuration.
 * Local issuer mode is strictly restricted to loopback PUBLIC_BASE_URL origins.
 */
@ConfigurationProperties(prefix = "masrufi.security")
public class LocalOidcProperties {

    private String authMode = "external";
    private String publicBaseUrl = "http://localhost:8080";
    private LocalIssuer localIssuer = new LocalIssuer();

    public String getAuthMode() {
        return authMode;
    }

    public void setAuthMode(String authMode) {
        this.authMode = authMode;
    }

    public String getPublicBaseUrl() {
        return publicBaseUrl;
    }

    public void setPublicBaseUrl(String publicBaseUrl) {
        this.publicBaseUrl = publicBaseUrl;
    }

    public LocalIssuer getLocalIssuer() {
        return localIssuer;
    }

    public void setLocalIssuer(LocalIssuer localIssuer) {
        this.localIssuer = localIssuer;
    }

    public static class LocalIssuer {
        private String agentUsername = "";
        private String agentPassword = "";
        private String signerUsername = "";
        private String signerPassword = "";

        public String getAgentUsername() {
            return agentUsername;
        }

        public void setAgentUsername(String agentUsername) {
            this.agentUsername = agentUsername;
        }

        public String getAgentPassword() {
            return agentPassword;
        }

        public void setAgentPassword(String agentPassword) {
            this.agentPassword = agentPassword;
        }

        public String getSignerUsername() {
            return signerUsername;
        }

        public void setSignerUsername(String signerUsername) {
            this.signerUsername = signerUsername;
        }

        public String getSignerPassword() {
            return signerPassword;
        }

        public void setSignerPassword(String signerPassword) {
            this.signerPassword = signerPassword;
        }
    }
}
