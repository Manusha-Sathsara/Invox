package com.invox.tenant.security;

import com.invox.security.InvoxSecurityProperties;
import com.invox.security.RsaJwtVerifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Reuses {@link WorkspaceTokenService}'s public key for verifying inbound
 * {@code X-Workspace-Token} headers so {@code tenant-service} only requires
 * a single private key configuration.
 */
@Configuration
public class WorkspaceJwtVerifierConfiguration {

    @Bean("workspaceJwtVerifier")
    public RsaJwtVerifier workspaceJwtVerifier(
            WorkspaceTokenService workspaceTokenService,
            InvoxSecurityProperties securityProperties
    ) {
        InvoxSecurityProperties.TokenSource source = new InvoxSecurityProperties.TokenSource();
        source.setIssuer(workspaceTokenService.getIssuer());
        source.setHeaderName(securityProperties.getWorkspaceToken().getHeaderName());
        source.setPublicKeyPem(workspaceTokenService.getPublicKeyPem());
        return new RsaJwtVerifier("workspace token", source, securityProperties.getClockSkewSeconds());
    }
}
