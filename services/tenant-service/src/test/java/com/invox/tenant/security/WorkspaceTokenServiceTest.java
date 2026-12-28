package com.invox.tenant.security;

import com.invox.security.InvoxPermission;
import com.invox.security.InvoxSecurityProperties;
import com.invox.security.RsaJwtVerifier;
import com.invox.security.WorkspaceRole;
import com.invox.tenant.config.WorkspaceTokenProperties;
import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkspaceTokenServiceTest {

    @Test
    void failsClosedWhenNoPrivateKeyConfiguredAndEphemeralDisabled() {
        WorkspaceTokenProperties properties = new WorkspaceTokenProperties();
        properties.setGenerateEphemeralKey(false);

        assertThatThrownBy(() -> new WorkspaceTokenService(properties))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("private key is not configured");
    }

    @Test
    void failsClosedWhenPrivateKeyPathDoesNotExist() {
        WorkspaceTokenProperties properties = new WorkspaceTokenProperties();
        properties.setPrivateKeyPath("Z:/nonexistent/invox-missing-key.pem");

        assertThatThrownBy(() -> new WorkspaceTokenService(properties))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("does not point to a regular file");
    }

    @Test
    void failsClosedOnInvalidTtlAndBlankIssuer() {
        WorkspaceTokenProperties badTtl = new WorkspaceTokenProperties();
        badTtl.setGenerateEphemeralKey(true);
        badTtl.setTtlSeconds(0);
        assertThatThrownBy(() -> new WorkspaceTokenService(badTtl))
                .isInstanceOf(IllegalStateException.class);

        WorkspaceTokenProperties badIssuer = new WorkspaceTokenProperties();
        badIssuer.setGenerateEphemeralKey(true);
        badIssuer.setIssuer("  ");
        assertThatThrownBy(() -> new WorkspaceTokenService(badIssuer))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void mintsRs256TokenVerifiableAgainstJwksAndPem() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        String pkcs8Pem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(pair.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----";

        WorkspaceTokenProperties properties = new WorkspaceTokenProperties();
        properties.setPrivateKeyPem(pkcs8Pem);
        properties.setIssuer("invox-tenant-service");
        properties.setKeyId("test-kid-1");
        properties.setTtlSeconds(600);

        WorkspaceTokenService service = new WorkspaceTokenService(properties);
        UUID tenantId = UUID.randomUUID();
        WorkspaceTokenService.IssuedWorkspaceToken issued =
                service.mint("user-123", "alice@acme.test", tenantId, WorkspaceRole.ADMIN, 3L);

        assertThat(issued.expiresIn()).isEqualTo(600L);

        // Verify via published JWKS JSON
        Map<String, Object> jwksJson = service.getPublicJwkSetJson();
        JWKSet jwkSet = JWKSet.parse(jwksJson);
        assertThat(jwkSet.getKeys()).hasSize(1);
        RSAKey rsaKey = (RSAKey) jwkSet.getKeyByKeyId("test-kid-1");
        assertThat(rsaKey).isNotNull();
        assertThat(rsaKey.isPrivate()).isFalse();

        SignedJWT signedJwt = SignedJWT.parse(issued.token());
        JWSVerifier jwsVerifier = new RSASSAVerifier(rsaKey.toRSAPublicKey());
        assertThat(signedJwt.verify(jwsVerifier)).isTrue();

        // Verify via RsaJwtVerifier using SPKI public key PEM
        InvoxSecurityProperties.TokenSource source = new InvoxSecurityProperties.TokenSource();
        source.setIssuer("invox-tenant-service");
        source.setPublicKeyPem(service.getPublicKeyPem());
        source.setHeaderName("X-Workspace-Token");
        RsaJwtVerifier verifier = new RsaJwtVerifier("workspace token", source, 30);

        JWTClaimsSet claims = verifier.verify(issued.token());
        assertThat(claims.getSubject()).isEqualTo("user-123");
        assertThat(claims.getStringClaim("email")).isEqualTo("alice@acme.test");
        assertThat(claims.getStringClaim("tenant_id")).isEqualTo(tenantId.toString());
        assertThat(claims.getStringClaim("role")).isEqualTo("ADMIN");
        assertThat(claims.getLongClaim("membership_ver")).isEqualTo(3L);
        @SuppressWarnings("unchecked")
        List<String> perms = (List<String>) claims.getClaim("perms");
        assertThat(perms).containsExactlyInAnyOrderElementsOf(
                InvoxPermission.authoritiesForRole(WorkspaceRole.ADMIN)
        );
    }

    @Test
    void loadsPkcs8PrivateKeyFromFilePath() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        String pkcs8Pem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(pair.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----";

        Path tempKey = Files.createTempFile("invox-ws-key-", ".pem");
        try {
            Files.writeString(tempKey, pkcs8Pem);
            WorkspaceTokenProperties properties = new WorkspaceTokenProperties();
            properties.setPrivateKeyPath(tempKey.toString());
            WorkspaceTokenService service = new WorkspaceTokenService(properties);
            assertThat(service.mint("sub-1", "a@b.test", UUID.randomUUID(), WorkspaceRole.VIEWER, 1L).token())
                    .isNotBlank();
        } finally {
            Files.deleteIfExists(tempKey);
        }
    }
}
