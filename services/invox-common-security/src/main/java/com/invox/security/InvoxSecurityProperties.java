package com.invox.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * Configuration properties for Invox dual-token zero-trust verification.
 * All required token issuer and key sources fail closed at startup when missing or invalid.
 */
@ConfigurationProperties(prefix = "invox.security")
public class InvoxSecurityProperties {

    private TokenSource apimAssertion = TokenSource.withDefaults(null, "X-JWT-Assertion");
    private TokenSource workspaceToken = TokenSource.withDefaults("invox-tenant-service", "X-Workspace-Token");
    private long clockSkewSeconds = 30;
    private List<String> permitAllPaths = List.of("/actuator/health/**", "/actuator/info");
    private List<String> identityOnlyPaths = List.of();
    private boolean requireWorkspaceTokenByDefault = true;

    public TokenSource getApimAssertion() {
        return apimAssertion;
    }

    public void setApimAssertion(TokenSource apimAssertion) {
        this.apimAssertion = apimAssertion != null ? apimAssertion : new TokenSource();
    }

    public TokenSource getWorkspaceToken() {
        return workspaceToken;
    }

    public void setWorkspaceToken(TokenSource workspaceToken) {
        this.workspaceToken = workspaceToken != null ? workspaceToken : new TokenSource();
    }

    public long getClockSkewSeconds() {
        return clockSkewSeconds;
    }

    public void setClockSkewSeconds(long clockSkewSeconds) {
        this.clockSkewSeconds = clockSkewSeconds;
    }

    public List<String> getPermitAllPaths() {
        return permitAllPaths;
    }

    public void setPermitAllPaths(List<String> permitAllPaths) {
        this.permitAllPaths = permitAllPaths == null ? List.of() : List.copyOf(permitAllPaths);
    }

    public List<String> getIdentityOnlyPaths() {
        return identityOnlyPaths;
    }

    public void setIdentityOnlyPaths(List<String> identityOnlyPaths) {
        this.identityOnlyPaths = identityOnlyPaths == null ? List.of() : List.copyOf(identityOnlyPaths);
    }

    public boolean isRequireWorkspaceTokenByDefault() {
        return requireWorkspaceTokenByDefault;
    }

    public void setRequireWorkspaceTokenByDefault(boolean requireWorkspaceTokenByDefault) {
        this.requireWorkspaceTokenByDefault = requireWorkspaceTokenByDefault;
    }

    /**
     * Key material and issuer configuration for a single RS256-signed token header.
     */
    public static class TokenSource {

        private String issuer;
        private String expectedAudience;
        private String publicKeyPem;
        private String publicKeyPath;
        private String jwksUri;
        private String headerName;
        private long jwksCacheSeconds = 300;

        public TokenSource() {
        }

        private static TokenSource withDefaults(String issuer, String headerName) {
            TokenSource source = new TokenSource();
            source.issuer = issuer;
            source.headerName = headerName;
            return source;
        }

        public String getIssuer() {
            return issuer;
        }

        public void setIssuer(String issuer) {
            this.issuer = issuer;
        }

        public String getExpectedAudience() {
            return expectedAudience;
        }

        public void setExpectedAudience(String expectedAudience) {
            this.expectedAudience = expectedAudience;
        }

        public String getPublicKeyPem() {
            return publicKeyPem;
        }

        public void setPublicKeyPem(String publicKeyPem) {
            this.publicKeyPem = publicKeyPem;
        }

        public String getPublicKeyPath() {
            return publicKeyPath;
        }

        public void setPublicKeyPath(String publicKeyPath) {
            this.publicKeyPath = publicKeyPath;
        }

        public String getJwksUri() {
            return jwksUri;
        }

        public void setJwksUri(String jwksUri) {
            this.jwksUri = jwksUri;
        }

        public String getHeaderName() {
            return headerName;
        }

        public void setHeaderName(String headerName) {
            this.headerName = headerName;
        }

        public long getJwksCacheSeconds() {
            return jwksCacheSeconds;
        }

        public void setJwksCacheSeconds(long jwksCacheSeconds) {
            this.jwksCacheSeconds = jwksCacheSeconds;
        }
    }
}
