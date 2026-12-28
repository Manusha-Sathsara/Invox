package com.invox.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSObject;
import com.nimbusds.jose.Payload;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;

class RsaJwtVerifierTest {

    private static final String ISSUER = "invox-tenant-service";
    private static final String HS256_SECRET = "0123456789abcdef0123456789abcdef";

    @Test
    void validRs256TokenWithSpkiPemReturnsExpectedClaims() throws Exception {
        KeyPair keyPair = TestKeyPairSupport.generateRsaKeyPair();
        InvoxSecurityProperties.TokenSource source = pemSource(ISSUER, TestKeyPairSupport.toPublicKeyPem(keyPair.getPublic()));
        RsaJwtVerifier verifier = new RsaJwtVerifier("workspace-token", source, 30);

        UUID tenantId = UUID.randomUUID();
        String token = TestKeyPairSupport.signRs256(
                keyPair,
                ISSUER,
                "user-sub-1",
                "alice@invox.test",
                tenantId,
                "ADMIN",
                Instant.now().plusSeconds(300),
                Map.of("membership_ver", 7L)
        );

        JWTClaimsSet claims = verifier.verify(token);

        assertThat(claims.getIssuer()).isEqualTo(ISSUER);
        assertThat(claims.getSubject()).isEqualTo("user-sub-1");
        assertThat(claims.getStringClaim("email")).isEqualTo("alice@invox.test");
        assertThat(claims.getStringClaim("tenant_id")).isEqualTo(tenantId.toString());
        assertThat(claims.getStringClaim("role")).isEqualTo("ADMIN");
        assertThat(claims.getLongClaim("membership_ver")).isEqualTo(7L);
        assertThat(verifier.getHeaderName()).isEqualTo("X-Workspace-Token");
    }

    @Test
    void validRs256TokenWithX509CertificatePemSucceeds() throws Exception {
        KeyPair keyPair = TestKeyPairSupport.generateRsaKeyPair();
        String certPem = TestKeyPairSupport.toSelfSignedCertificatePem(keyPair, "apim.invox.local");
        InvoxSecurityProperties.TokenSource source = pemSource("https://apim.invox.local/oauth2/token", certPem);
        source.setHeaderName("X-JWT-Assertion");
        RsaJwtVerifier verifier = new RsaJwtVerifier("apim-assertion", source, 30);

        String token = TestKeyPairSupport.signRs256(
                keyPair,
                "https://apim.invox.local/oauth2/token",
                "sub-cert-user",
                "cert@invox.test",
                null,
                null,
                Instant.now().plusSeconds(300),
                Map.of()
        );

        JWTClaimsSet claims = verifier.verify(token);

        assertThat(claims.getSubject()).isEqualTo("sub-cert-user");
        assertThat(claims.getStringClaim("email")).isEqualTo("cert@invox.test");
        assertThat(verifier.getHeaderName()).isEqualTo("X-JWT-Assertion");
    }

    @Test
    void validRs256TokenVerifiedViaPublicKeyPathTempFile(@TempDir Path tempDir) throws Exception {
        KeyPair keyPair = TestKeyPairSupport.generateRsaKeyPair();
        Path pemFile = tempDir.resolve("workspace-public.pem");
        Files.writeString(pemFile, TestKeyPairSupport.toPublicKeyPem(keyPair.getPublic()), StandardCharsets.UTF_8);

        InvoxSecurityProperties.TokenSource source = new InvoxSecurityProperties.TokenSource();
        source.setIssuer(ISSUER);
        source.setHeaderName("X-Workspace-Token");
        source.setPublicKeyPath(pemFile.toString());

        RsaJwtVerifier verifier = new RsaJwtVerifier("workspace-token", source, 30);
        String token = TestKeyPairSupport.signRs256(
                keyPair,
                ISSUER,
                "sub-file-user",
                "file@invox.test",
                null,
                null,
                Instant.now().plusSeconds(300),
                Map.of()
        );

        JWTClaimsSet claims = verifier.verify(token);

        assertThat(claims.getSubject()).isEqualTo("sub-file-user");
        assertThat(claims.getStringClaim("email")).isEqualTo("file@invox.test");
    }

    @Test
    void validRs256TokenVerifiedViaCertificatePathTempFile(@TempDir Path tempDir) throws IOException {
        KeyPair keyPair = TestKeyPairSupport.generateRsaKeyPair();
        Path certFile = tempDir.resolve("apim-cert.pem");
        Files.writeString(certFile, TestKeyPairSupport.toSelfSignedCertificatePem(keyPair, "wso2-apim"), StandardCharsets.UTF_8);

        InvoxSecurityProperties.TokenSource source = new InvoxSecurityProperties.TokenSource();
        source.setIssuer(ISSUER);
        source.setHeaderName("X-JWT-Assertion");
        source.setPublicKeyPath(certFile.toString());

        RsaJwtVerifier verifier = new RsaJwtVerifier("apim-assertion", source, 30);
        String token = TestKeyPairSupport.signRs256(
                keyPair,
                ISSUER,
                "sub-cert-file",
                "certfile@invox.test",
                null,
                null,
                Instant.now().plusSeconds(300),
                Map.of()
        );

        assertThat(verifier.verify(token).getSubject()).isEqualTo("sub-cert-file");
    }

    @Test
    void jwksEndpointSelectsMatchingKidCachesAndThrottlesUnknownKidRefresh() throws Exception {
        KeyPair key1 = TestKeyPairSupport.generateRsaKeyPair();
        KeyPair key2 = TestKeyPairSupport.generateRsaKeyPair();
        KeyPair unknownKey = TestKeyPairSupport.generateRsaKeyPair();
        String jwksJson = new JWKSet(List.of(
                TestKeyPairSupport.toRsaJwk(key1, "kid-1"),
                TestKeyPairSupport.toRsaJwk(key2, "kid-2")
        )).toString(true);

        AtomicInteger requestCount = new AtomicInteger();
        HttpServer server = startJwksServer(jwksJson, requestCount);
        try {
            InvoxSecurityProperties.TokenSource source = new InvoxSecurityProperties.TokenSource();
            source.setIssuer(ISSUER);
            source.setHeaderName("X-JWT-Assertion");
            source.setJwksUri("http://127.0.0.1:" + server.getAddress().getPort() + "/oauth2/jwks");
            source.setJwksCacheSeconds(300);

            RsaJwtVerifier verifier = new RsaJwtVerifier("apim-assertion", source, 30);

            String tokenKid2 = TestKeyPairSupport.signRs256(
                    key2, "kid-2", ISSUER, "user-kid-2", "k2@invox.test",
                    null, null, Instant.now().plusSeconds(300), null, Map.of()
            );
            String tokenKid1 = TestKeyPairSupport.signRs256(
                    key1, "kid-1", ISSUER, "user-kid-1", "k1@invox.test",
                    null, null, Instant.now().plusSeconds(300), null, Map.of()
            );
            String tokenUnknownKid = TestKeyPairSupport.signRs256(
                    unknownKey, "kid-unknown", ISSUER, "user-unknown", "u@invox.test",
                    null, null, Instant.now().plusSeconds(300), null, Map.of()
            );
            String tokenAnotherUnknownKid = TestKeyPairSupport.signRs256(
                    unknownKey, "kid-unknown-2", ISSUER, "user-unknown-2", "u2@invox.test",
                    null, null, Instant.now().plusSeconds(300), null, Map.of()
            );

            assertThat(verifier.verify(tokenKid2).getSubject()).isEqualTo("user-kid-2");
            assertThat(verifier.verify(tokenKid1).getSubject()).isEqualTo("user-kid-1");
            assertThat(requestCount.get()).isEqualTo(1);

            assertThatThrownBy(() -> verifier.verify(tokenUnknownKid))
                    .isInstanceOf(JwtVerificationException.class);
            assertThat(requestCount.get()).isEqualTo(2);

            assertThatThrownBy(() -> verifier.verify(tokenAnotherUnknownKid))
                    .isInstanceOf(JwtVerificationException.class);
            assertThat(requestCount.get()).isEqualTo(2);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void coldStartUnknownKidFetchesJwksOnlyOnce() throws Exception {
        KeyPair knownKey = TestKeyPairSupport.generateRsaKeyPair();
        KeyPair unknownKey = TestKeyPairSupport.generateRsaKeyPair();
        String jwksJson = new JWKSet(List.of(
                TestKeyPairSupport.toRsaJwk(knownKey, "kid-known")
        )).toString(true);

        AtomicInteger requestCount = new AtomicInteger();
        HttpServer server = startJwksServer(jwksJson, requestCount);
        try {
            InvoxSecurityProperties.TokenSource source = new InvoxSecurityProperties.TokenSource();
            source.setIssuer(ISSUER);
            source.setHeaderName("X-JWT-Assertion");
            source.setJwksUri("http://127.0.0.1:" + server.getAddress().getPort() + "/oauth2/jwks");
            source.setJwksCacheSeconds(300);

            RsaJwtVerifier verifier = new RsaJwtVerifier("apim-assertion", source, 30);

            String firstUnknown = TestKeyPairSupport.signRs256(
                    unknownKey, "kid-unknown-cold", ISSUER, "user-1", null,
                    null, null, Instant.now().plusSeconds(300), null, Map.of()
            );
            String secondUnknown = TestKeyPairSupport.signRs256(
                    unknownKey, "kid-unknown-cold-2", ISSUER, "user-2", null,
                    null, null, Instant.now().plusSeconds(300), null, Map.of()
            );

            assertThatThrownBy(() -> verifier.verify(firstUnknown))
                    .isInstanceOf(JwtVerificationException.class);
            assertThat(requestCount.get()).isEqualTo(1);

            assertThatThrownBy(() -> verifier.verify(secondUnknown))
                    .isInstanceOf(JwtVerificationException.class);
            assertThat(requestCount.get()).isEqualTo(1);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void postTtlExpiryUnknownKidFetchesJwksOnlyOnce() throws Exception {
        KeyPair knownKey = TestKeyPairSupport.generateRsaKeyPair();
        KeyPair unknownKey = TestKeyPairSupport.generateRsaKeyPair();
        String jwksJson = new JWKSet(List.of(
                TestKeyPairSupport.toRsaJwk(knownKey, "kid-known")
        )).toString(true);

        AtomicInteger requestCount = new AtomicInteger();
        HttpServer server = startJwksServer(jwksJson, requestCount);
        try {
            InvoxSecurityProperties.TokenSource source = new InvoxSecurityProperties.TokenSource();
            source.setIssuer(ISSUER);
            source.setHeaderName("X-JWT-Assertion");
            source.setJwksUri("http://127.0.0.1:" + server.getAddress().getPort() + "/oauth2/jwks");
            source.setJwksCacheSeconds(1);

            RsaJwtVerifier verifier = new RsaJwtVerifier("apim-assertion", source, 30);

            String validToken = TestKeyPairSupport.signRs256(
                    knownKey, "kid-known", ISSUER, "user-known", null,
                    null, null, Instant.now().plusSeconds(300), null, Map.of()
            );
            String unknownAfterTtl = TestKeyPairSupport.signRs256(
                    unknownKey, "kid-unknown-post-ttl", ISSUER, "user-unknown", null,
                    null, null, Instant.now().plusSeconds(300), null, Map.of()
            );

            assertThat(verifier.verify(validToken).getSubject()).isEqualTo("user-known");
            assertThat(requestCount.get()).isEqualTo(1);

            Thread.sleep(1150L);

            assertThatThrownBy(() -> verifier.verify(unknownAfterTtl))
                    .isInstanceOf(JwtVerificationException.class);
            assertThat(requestCount.get()).isEqualTo(2);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void jwksEndpointIgnoresEncryptionAndNonRs256Keys() throws Exception {
        KeyPair validKey = TestKeyPairSupport.generateRsaKeyPair();
        KeyPair encKey = TestKeyPairSupport.generateRsaKeyPair();
        KeyPair rs512Key = TestKeyPairSupport.generateRsaKeyPair();
        RSAKey encJwk = new RSAKey.Builder((RSAPublicKey) encKey.getPublic())
                .keyUse(KeyUse.ENCRYPTION)
                .algorithm(JWSAlgorithm.RS256)
                .keyID("kid-enc")
                .build();
        RSAKey rs512Jwk = new RSAKey.Builder((RSAPublicKey) rs512Key.getPublic())
                .keyUse(KeyUse.SIGNATURE)
                .algorithm(JWSAlgorithm.RS512)
                .keyID("kid-rs512")
                .build();
        String jwksJson = new JWKSet(List.of(
                TestKeyPairSupport.toRsaJwk(validKey, "kid-valid"),
                encJwk,
                rs512Jwk
        )).toString(true);

        HttpServer server = startJwksServer(jwksJson, new AtomicInteger());
        try {
            InvoxSecurityProperties.TokenSource source = new InvoxSecurityProperties.TokenSource();
            source.setIssuer(ISSUER);
            source.setHeaderName("X-JWT-Assertion");
            source.setJwksUri("http://127.0.0.1:" + server.getAddress().getPort() + "/jwks");

            RsaJwtVerifier verifier = new RsaJwtVerifier("apim-assertion", source, 30);

            String validToken = TestKeyPairSupport.signRs256(
                    validKey, "kid-valid", ISSUER, "user-valid", null,
                    null, null, Instant.now().plusSeconds(300), null, Map.of()
            );
            String encToken = TestKeyPairSupport.signRs256(
                    encKey, "kid-enc", ISSUER, "user-1", null,
                    null, null, Instant.now().plusSeconds(300), null, Map.of()
            );
            String rs512Token = TestKeyPairSupport.signRs256(
                    rs512Key, "kid-rs512", ISSUER, "user-2", null,
                    null, null, Instant.now().plusSeconds(300), null, Map.of()
            );

            assertThat(verifier.verify(validToken).getSubject()).isEqualTo("user-valid");
            assertThatThrownBy(() -> verifier.verify(encToken))
                    .isInstanceOf(JwtVerificationException.class);
            assertThatThrownBy(() -> verifier.verify(rs512Token))
                    .isInstanceOf(JwtVerificationException.class);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void tokenSignedByDifferentRsaKeyThrowsJwtVerificationException() {
        KeyPair trustedKey = TestKeyPairSupport.generateRsaKeyPair();
        KeyPair attackerKey = TestKeyPairSupport.generateRsaKeyPair();
        RsaJwtVerifier verifier = new RsaJwtVerifier(
                "workspace-token",
                pemSource(ISSUER, TestKeyPairSupport.toPublicKeyPem(trustedKey.getPublic())),
                30
        );

        String forged = TestKeyPairSupport.signRs256(
                attackerKey, ISSUER, "user-1", "a@invox.test",
                null, null, Instant.now().plusSeconds(300), Map.of()
        );

        assertThatThrownBy(() -> verifier.verify(forged))
                .isInstanceOf(JwtVerificationException.class);
    }

    @Test
    void embeddedJwkHeaderCannotBypassSignatureVerification() {
        KeyPair trustedKey = TestKeyPairSupport.generateRsaKeyPair();
        KeyPair attackerKey = TestKeyPairSupport.generateRsaKeyPair();
        RsaJwtVerifier verifier = new RsaJwtVerifier(
                "workspace-token",
                pemSource(ISSUER, TestKeyPairSupport.toPublicKeyPem(trustedKey.getPublic())),
                30
        );

        String forgedWithEmbeddedJwk = TestKeyPairSupport.signRsaWithAlgorithm(
                attackerKey, JWSAlgorithm.RS256, "attacker-kid", true,
                ISSUER, "user-1", "a@invox.test", null, null,
                Instant.now().plusSeconds(300), null, Map.of()
        );

        assertThatThrownBy(() -> verifier.verify(forgedWithEmbeddedJwk))
                .isInstanceOf(JwtVerificationException.class);
    }

    @Test
    void wrongAndMissingIssuerThrowJwtVerificationException() {
        KeyPair keyPair = TestKeyPairSupport.generateRsaKeyPair();
        RsaJwtVerifier verifier = new RsaJwtVerifier(
                "workspace-token",
                pemSource(ISSUER, TestKeyPairSupport.toPublicKeyPem(keyPair.getPublic())),
                30
        );

        String wrongIssuer = TestKeyPairSupport.signRs256(
                keyPair, "other-issuer", "user-1", null,
                null, null, Instant.now().plusSeconds(300), Map.of()
        );
        String missingIssuer = TestKeyPairSupport.signRs256(
                keyPair, null, "user-1", null,
                null, null, Instant.now().plusSeconds(300), Map.of()
        );

        assertThatThrownBy(() -> verifier.verify(wrongIssuer))
                .isInstanceOf(JwtVerificationException.class);
        assertThatThrownBy(() -> verifier.verify(missingIssuer))
                .isInstanceOf(JwtVerificationException.class);
    }

    @Test
    void expirationAndNotBeforeRespectClockSkew() {
        KeyPair keyPair = TestKeyPairSupport.generateRsaKeyPair();
        RsaJwtVerifier verifier = new RsaJwtVerifier(
                "workspace-token",
                pemSource(ISSUER, TestKeyPairSupport.toPublicKeyPem(keyPair.getPublic())),
                30
        );
        Instant now = Instant.now();

        String expiredBeyondSkew = TestKeyPairSupport.signRs256(
                keyPair, ISSUER, "user-1", null,
                null, null, now.minusSeconds(120), Map.of()
        );
        String missingExp = TestKeyPairSupport.signRs256(
                keyPair, ISSUER, "user-1", null,
                null, null, null, Map.of()
        );
        String expiredWithinSkew = TestKeyPairSupport.signRs256(
                keyPair, ISSUER, "user-within-skew", null,
                null, null, now.minusSeconds(10), Map.of()
        );
        String nbfBeyondSkew = TestKeyPairSupport.signRs256(
                keyPair, null, ISSUER, "user-future", null,
                null, null, now.plusSeconds(300), now.plusSeconds(120), Map.of()
        );
        String nbfWithinSkew = TestKeyPairSupport.signRs256(
                keyPair, null, ISSUER, "user-nbf-ok", null,
                null, null, now.plusSeconds(300), now.plusSeconds(10), Map.of()
        );

        assertThatThrownBy(() -> verifier.verify(expiredBeyondSkew))
                .isInstanceOf(JwtVerificationException.class);
        assertThatThrownBy(() -> verifier.verify(missingExp))
                .isInstanceOf(JwtVerificationException.class);
        assertThat(verifier.verify(expiredWithinSkew).getSubject()).isEqualTo("user-within-skew");
        assertThatThrownBy(() -> verifier.verify(nbfBeyondSkew))
                .isInstanceOf(JwtVerificationException.class);
        assertThat(verifier.verify(nbfWithinSkew).getSubject()).isEqualTo("user-nbf-ok");
    }

    @Test
    void algNoneHs256AndRs384ThrowJwtVerificationException() {
        KeyPair keyPair = TestKeyPairSupport.generateRsaKeyPair();
        RsaJwtVerifier verifier = new RsaJwtVerifier(
                "workspace-token",
                pemSource(ISSUER, TestKeyPairSupport.toPublicKeyPem(keyPair.getPublic())),
                30
        );
        Instant exp = Instant.now().plusSeconds(300);

        String plain = TestKeyPairSupport.unsignedPlainJwt(ISSUER, "user-1", exp);
        String hs256 = TestKeyPairSupport.signHs256(HS256_SECRET, ISSUER, "user-1", exp);
        String rs384 = TestKeyPairSupport.signRsaWithAlgorithm(
                keyPair, JWSAlgorithm.RS384, null, false, ISSUER, "user-1",
                null, null, null, exp, null, Map.of()
        );

        assertThatThrownBy(() -> verifier.verify(plain))
                .isInstanceOf(JwtVerificationException.class);
        assertThatThrownBy(() -> verifier.verify(hs256))
                .isInstanceOf(JwtVerificationException.class);
        assertThatThrownBy(() -> verifier.verify(rs384))
                .isInstanceOf(JwtVerificationException.class);
    }

    @Test
    void missingOrBlankSubAndMalformedInputsThrowJwtVerificationException() {
        KeyPair keyPair = TestKeyPairSupport.generateRsaKeyPair();
        RsaJwtVerifier verifier = new RsaJwtVerifier(
                "workspace-token",
                pemSource(ISSUER, TestKeyPairSupport.toPublicKeyPem(keyPair.getPublic())),
                30
        );
        Instant exp = Instant.now().plusSeconds(300);

        String missingSub = TestKeyPairSupport.signRs256(
                keyPair, ISSUER, null, null, null, null, exp, Map.of()
        );
        String blankSub = TestKeyPairSupport.signRs256(
                keyPair, ISSUER, "   ", null, null, null, exp, Map.of()
        );

        assertThatThrownBy(() -> verifier.verify(missingSub))
                .isInstanceOf(JwtVerificationException.class);
        assertThatThrownBy(() -> verifier.verify(blankSub))
                .isInstanceOf(JwtVerificationException.class);
        assertThatThrownBy(() -> verifier.verify(null))
                .isInstanceOf(JwtVerificationException.class);
        assertThatThrownBy(() -> verifier.verify(""))
                .isInstanceOf(JwtVerificationException.class);
        assertThatThrownBy(() -> verifier.verify("   "))
                .isInstanceOf(JwtVerificationException.class);
        assertThatThrownBy(() -> verifier.verify("not-a-jwt"))
                .isInstanceOf(JwtVerificationException.class);
    }

    @Test
    void constructorFailsClosedOnMissingKeySourceBlankIssuerOrInvalidConfig(@TempDir Path tempDir) {
        KeyPair rsaKey = TestKeyPairSupport.generateRsaKeyPair();
        KeyPair ecKey = TestKeyPairSupport.generateEcKeyPair();

        InvoxSecurityProperties.TokenSource noKeySource = new InvoxSecurityProperties.TokenSource();
        noKeySource.setIssuer(ISSUER);
        noKeySource.setHeaderName("X-Workspace-Token");

        InvoxSecurityProperties.TokenSource blankIssuer = pemSource(
                "   ", TestKeyPairSupport.toPublicKeyPem(rsaKey.getPublic())
        );

        InvoxSecurityProperties.TokenSource badPem = pemSource(ISSUER, "not-a-valid-pem");
        InvoxSecurityProperties.TokenSource ecPem = pemSource(ISSUER, TestKeyPairSupport.toPublicKeyPem(ecKey.getPublic()));

        InvoxSecurityProperties.TokenSource missingFile = new InvoxSecurityProperties.TokenSource();
        missingFile.setIssuer(ISSUER);
        missingFile.setPublicKeyPath(tempDir.resolve("does-not-exist.pem").toString());

        InvoxSecurityProperties.TokenSource ftpJwks = new InvoxSecurityProperties.TokenSource();
        ftpJwks.setIssuer(ISSUER);
        ftpJwks.setJwksUri("ftp://example.com/jwks.json");

        InvoxSecurityProperties.TokenSource badJwks = new InvoxSecurityProperties.TokenSource();
        badJwks.setIssuer(ISSUER);
        badJwks.setJwksUri("http://bad host/jwks");

        assertThatThrownBy(() -> new RsaJwtVerifier("workspace-token", noKeySource, 30))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new RsaJwtVerifier("workspace-token", blankIssuer, 30))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new RsaJwtVerifier("workspace-token", badPem, 30))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new RsaJwtVerifier("workspace-token", ecPem, 30))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new RsaJwtVerifier("workspace-token", missingFile, 30))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new RsaJwtVerifier("workspace-token", ftpJwks, 30))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new RsaJwtVerifier("workspace-token", badJwks, 30))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void oversizedJwksResponseIsRejected() throws Exception {
        KeyPair keyPair = TestKeyPairSupport.generateRsaKeyPair();
        byte[] oversized = new byte[1024 * 1024 + 4096];
        java.util.Arrays.fill(oversized, (byte) ' ');
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/jwks", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, oversized.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(oversized);
            }
        });
        server.start();
        try {
            InvoxSecurityProperties.TokenSource source = new InvoxSecurityProperties.TokenSource();
            source.setIssuer(ISSUER);
            source.setHeaderName("X-JWT-Assertion");
            source.setJwksUri("http://127.0.0.1:" + server.getAddress().getPort() + "/jwks");
            RsaJwtVerifier verifier = new RsaJwtVerifier("apim-assertion", source, 30);

            String token = TestKeyPairSupport.signRs256(
                    keyPair, "kid-1", ISSUER, "user-1", null,
                    null, null, Instant.now().plusSeconds(300), null, Map.of()
            );

            assertThatThrownBy(() -> verifier.verify(token))
                    .isInstanceOf(JwtVerificationException.class);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void stalledJwksBodyTimesOutInsteadOfBlockingIndefinitely() throws Exception {
        KeyPair keyPair = TestKeyPairSupport.generateRsaKeyPair();
        CountDownLatch releaseServer = new CountDownLatch(1);
        AtomicBoolean serverFinished = new AtomicBoolean(false);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/jwks", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 128);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write("{\"keys\":[".getBytes(StandardCharsets.UTF_8));
                out.flush();
                try {
                    releaseServer.await(15, TimeUnit.SECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            } finally {
                serverFinished.set(true);
            }
        });
        server.start();
        try {
            InvoxSecurityProperties.TokenSource source = new InvoxSecurityProperties.TokenSource();
            source.setIssuer(ISSUER);
            source.setHeaderName("X-JWT-Assertion");
            source.setJwksUri("http://127.0.0.1:" + server.getAddress().getPort() + "/jwks");
            RsaJwtVerifier verifier = new RsaJwtVerifier("apim-assertion", source, 30);

            String token = TestKeyPairSupport.signRs256(
                    keyPair, "kid-1", ISSUER, "user-1", null,
                    null, null, Instant.now().plusSeconds(300), null, Map.of()
            );

            long startNanos = System.nanoTime();
            assertThatThrownBy(() -> verifier.verify(token))
                    .isInstanceOf(JwtVerificationException.class);
            Duration elapsed = Duration.ofNanos(System.nanoTime() - startNanos);
            assertThat(elapsed).isBetween(Duration.ofSeconds(4), Duration.ofSeconds(10));
            assertThat(serverFinished).isFalse();
        } finally {
            releaseServer.countDown();
            server.stop(0);
        }
    }

    @Test
    void malformedJwtAndUnparseableClaimsDoNotLeakSentinelInMessageCauseOrStackTrace() throws Exception {
        KeyPair keyPair = TestKeyPairSupport.generateRsaKeyPair();
        RsaJwtVerifier verifier = new RsaJwtVerifier(
                "workspace-token",
                pemSource(ISSUER, TestKeyPairSupport.toPublicKeyPem(keyPair.getPublic())),
                30
        );

        String rawSentinel = "SENTINEL_RAW_JWT_SECRET_9911";
        JwtVerificationException malformedEx = captureVerificationException(
                () -> verifier.verify("hdr." + rawSentinel + ".sig")
        );
        assertNoSentinelOrCause(malformedEx, rawSentinel);

        String claimSentinel = "SENTINEL_BAD_CLAIM_VALUE_7722";
        JWSObject signedBadPayload = new JWSObject(
                new JWSHeader.Builder(JWSAlgorithm.RS256).build(),
                new Payload("{\"sub\":\"" + claimSentinel + "\",\"exp\":\"not-a-number\"}")
        );
        signedBadPayload.sign(new RSASSASigner(keyPair.getPrivate()));
        String badClaimsJwt = signedBadPayload.serialize();

        JwtVerificationException claimsEx = captureVerificationException(
                () -> verifier.verify(badClaimsJwt)
        );
        assertNoSentinelOrCause(claimsEx, claimSentinel);
    }

    @Test
    void expectedAudienceMatchesSingleAndMultiAudienceClaim() {
        KeyPair keyPair = TestKeyPairSupport.generateRsaKeyPair();
        InvoxSecurityProperties.TokenSource source = pemSource(ISSUER, TestKeyPairSupport.toPublicKeyPem(keyPair.getPublic()));
        source.setExpectedAudience("invox-api");
        RsaJwtVerifier verifier = new RsaJwtVerifier("apim-assertion", source, 30);

        String singleAud = TestKeyPairSupport.signRs256WithAudience(
                keyPair, null, ISSUER, "user-single", List.of("invox-api"), Instant.now().plusSeconds(300)
        );
        String multiAud = TestKeyPairSupport.signRs256WithAudience(
                keyPair, null, ISSUER, "user-multi", List.of("other-client", "invox-api"), Instant.now().plusSeconds(300)
        );

        assertThat(verifier.verify(singleAud).getSubject()).isEqualTo("user-single");
        assertThat(verifier.verify(multiAud).getSubject()).isEqualTo("user-multi");
    }

    @Test
    void expectedAudienceMismatchOrMissingThrowsJwtVerificationException() {
        KeyPair keyPair = TestKeyPairSupport.generateRsaKeyPair();
        InvoxSecurityProperties.TokenSource source = pemSource(ISSUER, TestKeyPairSupport.toPublicKeyPem(keyPair.getPublic()));
        source.setExpectedAudience("invox-api");
        RsaJwtVerifier verifier = new RsaJwtVerifier("apim-assertion", source, 30);

        String wrongAud = TestKeyPairSupport.signRs256WithAudience(
                keyPair, null, ISSUER, "user-wrong", List.of("other-api"), Instant.now().plusSeconds(300)
        );
        String missingAud = TestKeyPairSupport.signRs256WithAudience(
                keyPair, null, ISSUER, "user-missing", null, Instant.now().plusSeconds(300)
        );

        assertThatThrownBy(() -> verifier.verify(wrongAud))
                .isInstanceOf(JwtVerificationException.class)
                .hasMessage("Token audience is invalid");
        assertThatThrownBy(() -> verifier.verify(missingAud))
                .isInstanceOf(JwtVerificationException.class)
                .hasMessage("Token audience is invalid");
    }

    @Test
    void blankExpectedAudienceSkipsAudienceCheck() {
        KeyPair keyPair = TestKeyPairSupport.generateRsaKeyPair();
        InvoxSecurityProperties.TokenSource source = pemSource(ISSUER, TestKeyPairSupport.toPublicKeyPem(keyPair.getPublic()));
        source.setExpectedAudience("   ");
        RsaJwtVerifier verifier = new RsaJwtVerifier("apim-assertion", source, 30);

        String noAud = TestKeyPairSupport.signRs256WithAudience(
                keyPair, null, ISSUER, "user-no-aud", null, Instant.now().plusSeconds(300)
        );
        assertThat(verifier.verify(noAud).getSubject()).isEqualTo("user-no-aud");
    }

    @Test
    void propertiesProvideExpectedSecureDefaults() {
        InvoxSecurityProperties props = new InvoxSecurityProperties();

        assertThat(props.getApimAssertion().getHeaderName()).isEqualTo("X-JWT-Assertion");
        assertThat(props.getApimAssertion().getExpectedAudience()).isNull();
        assertThat(props.getApimAssertion().getJwksCacheSeconds()).isEqualTo(300L);
        assertThat(props.getWorkspaceToken().getIssuer()).isEqualTo("invox-tenant-service");
        assertThat(props.getWorkspaceToken().getHeaderName()).isEqualTo("X-Workspace-Token");
        assertThat(props.getWorkspaceToken().getExpectedAudience()).isNull();
        assertThat(props.getWorkspaceToken().getJwksCacheSeconds()).isEqualTo(300L);
        assertThat(props.getClockSkewSeconds()).isEqualTo(30L);
        assertThat(props.getPermitAllPaths()).containsExactly("/actuator/health/**", "/actuator/info");
        assertThat(props.getIdentityOnlyPaths()).isEmpty();
        assertThat(props.isRequireWorkspaceTokenByDefault()).isTrue();
    }

    private static JwtVerificationException captureVerificationException(Runnable action) {
        try {
            action.run();
        } catch (JwtVerificationException ex) {
            return ex;
        }
        return fail("Expected JwtVerificationException");
    }

    private static void assertNoSentinelOrCause(JwtVerificationException ex, String sentinel) {
        assertThat(ex).isNotNull();
        assertThat(ex.getCause()).isNull();
        assertThat(ex.getMessage()).doesNotContain(sentinel);
        StringWriter stackBuffer = new StringWriter();
        ex.printStackTrace(new PrintWriter(stackBuffer));
        assertThat(stackBuffer.toString()).doesNotContain(sentinel);
    }

    private static InvoxSecurityProperties.TokenSource pemSource(String issuer, String pem) {
        InvoxSecurityProperties.TokenSource source = new InvoxSecurityProperties.TokenSource();
        source.setIssuer(issuer);
        source.setHeaderName("X-Workspace-Token");
        source.setPublicKeyPem(pem);
        return source;
    }

    private static HttpServer startJwksServer(String jwksJson, AtomicInteger requestCount) throws IOException {
        byte[] body = jwksJson.getBytes(StandardCharsets.UTF_8);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requestCount.incrementAndGet();
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        return server;
    }
}
