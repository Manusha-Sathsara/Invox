package com.invox.tenant.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "invox.workspace-token")
public class WorkspaceTokenProperties {

    private String issuer = "invox-tenant-service";
    private long ttlSeconds = 600L;
    private String keyId = "invox-workspace-1";
    private String privateKeyPem;
    private String privateKeyPath;
    private boolean generateEphemeralKey = false;

    public String getIssuer() {
        return issuer;
    }

    public void setIssuer(String issuer) {
        this.issuer = issuer;
    }

    public long getTtlSeconds() {
        return ttlSeconds;
    }

    public void setTtlSeconds(long ttlSeconds) {
        this.ttlSeconds = ttlSeconds;
    }

    public String getKeyId() {
        return keyId;
    }

    public void setKeyId(String keyId) {
        this.keyId = keyId;
    }

    public String getPrivateKeyPem() {
        return privateKeyPem;
    }

    public void setPrivateKeyPem(String privateKeyPem) {
        this.privateKeyPem = privateKeyPem;
    }

    public String getPrivateKeyPath() {
        return privateKeyPath;
    }

    public void setPrivateKeyPath(String privateKeyPath) {
        this.privateKeyPath = privateKeyPath;
    }

    public boolean isGenerateEphemeralKey() {
        return generateEphemeralKey;
    }

    public void setGenerateEphemeralKey(boolean generateEphemeralKey) {
        this.generateEphemeralKey = generateEphemeralKey;
    }
}
