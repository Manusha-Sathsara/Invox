package com.invox.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.PlainHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Shared RSA/JWT test fixtures for security module unit and integration tests.
 */
public final class TestKeyPairSupport {

    private static final DateTimeFormatter ASN1_UTC_TIME =
            DateTimeFormatter.ofPattern("yyMMddHHmmss'Z'").withZone(ZoneOffset.UTC);

    private TestKeyPairSupport() {
    }

    public static KeyPair generateRsaKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("RSA KeyPairGenerator unavailable", ex);
        }
    }

    public static KeyPair generateEcKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(256);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("EC KeyPairGenerator unavailable", ex);
        }
    }

    public static String toPublicKeyPem(PublicKey publicKey) {
        return toPem("PUBLIC KEY", publicKey.getEncoded());
    }

    public static String toSelfSignedCertificatePem(KeyPair keyPair, String commonName) {
        try {
            byte[] der = buildSelfSignedX509CertificateDer(keyPair, commonName);
            return toPem("CERTIFICATE", der);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to generate self-signed X.509 certificate", ex);
        }
    }

    public static RSAKey toRsaJwk(KeyPair keyPair, String kid) {
        return new RSAKey.Builder((RSAPublicKey) keyPair.getPublic())
                .keyUse(KeyUse.SIGNATURE)
                .algorithm(JWSAlgorithm.RS256)
                .keyID(kid)
                .build();
    }

    public static String signRs256(
            KeyPair keyPair,
            String issuer,
            String sub,
            String email,
            UUID tenantId,
            String role,
            Instant exp,
            Map<String, Object> customClaims
    ) {
        return signRs256(keyPair, null, issuer, sub, email, tenantId, role, exp, null, customClaims);
    }

    public static String signRs256(
            KeyPair keyPair,
            String kid,
            String issuer,
            String sub,
            String email,
            UUID tenantId,
            String role,
            Instant exp,
            Instant nbf,
            Map<String, Object> customClaims
    ) {
        return signRsaWithAlgorithm(
                keyPair,
                JWSAlgorithm.RS256,
                kid,
                false,
                issuer,
                sub,
                email,
                tenantId,
                role,
                exp,
                nbf,
                customClaims
        );
    }

    public static String signRs256WithAudience(
            KeyPair keyPair,
            String kid,
            String issuer,
            String sub,
            List<String> audience,
            Instant exp
    ) {
        try {
            JWSHeader.Builder headerBuilder = new JWSHeader.Builder(JWSAlgorithm.RS256);
            if (kid != null) {
                headerBuilder.keyID(kid);
            }
            JWTClaimsSet.Builder claimsBuilder = new JWTClaimsSet.Builder()
                    .issueTime(Date.from(Instant.now()));
            if (issuer != null) {
                claimsBuilder.issuer(issuer);
            }
            if (sub != null) {
                claimsBuilder.subject(sub);
            }
            if (audience != null) {
                claimsBuilder.audience(audience);
            }
            if (exp != null) {
                claimsBuilder.expirationTime(Date.from(exp));
            }
            SignedJWT signedJwt = new SignedJWT(headerBuilder.build(), claimsBuilder.build());
            signedJwt.sign(new RSASSASigner(keyPair.getPrivate()));
            return signedJwt.serialize();
        } catch (JOSEException ex) {
            throw new IllegalStateException("Failed to sign RSA JWT with audience", ex);
        }
    }

    public static String signRsaWithAlgorithm(
            KeyPair keyPair,
            JWSAlgorithm algorithm,
            String kid,
            boolean embedJwkHeader,
            String issuer,
            String sub,
            String email,
            UUID tenantId,
            String role,
            Instant exp,
            Instant nbf,
            Map<String, Object> customClaims
    ) {
        try {
            JWSHeader.Builder headerBuilder = new JWSHeader.Builder(algorithm);
            if (kid != null) {
                headerBuilder.keyID(kid);
            }
            if (embedJwkHeader) {
                headerBuilder.jwk(toRsaJwk(keyPair, kid));
            }
            JWTClaimsSet claims = buildClaims(issuer, sub, email, tenantId, role, exp, nbf, customClaims);
            SignedJWT signedJwt = new SignedJWT(headerBuilder.build(), claims);
            signedJwt.sign(new RSASSASigner(keyPair.getPrivate()));
            return signedJwt.serialize();
        } catch (JOSEException ex) {
            throw new IllegalStateException("Failed to sign RSA JWT", ex);
        }
    }

    public static String signHs256(String secret, String issuer, String sub, Instant exp) {
        try {
            JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.HS256).build();
            JWTClaimsSet claims = buildClaims(issuer, sub, null, null, null, exp, null, Map.of());
            SignedJWT signedJwt = new SignedJWT(header, claims);
            signedJwt.sign(new MACSigner(secret.getBytes(StandardCharsets.UTF_8)));
            return signedJwt.serialize();
        } catch (JOSEException ex) {
            throw new IllegalStateException("Failed to sign HS256 JWT", ex);
        }
    }

    public static String unsignedPlainJwt(String issuer, String sub, Instant exp) {
        JWTClaimsSet claims = buildClaims(issuer, sub, null, null, null, exp, null, Map.of());
        return new PlainJWT(new PlainHeader(), claims).serialize();
    }

    private static JWTClaimsSet buildClaims(
            String issuer,
            String sub,
            String email,
            UUID tenantId,
            String role,
            Instant exp,
            Instant nbf,
            Map<String, Object> customClaims
    ) {
        JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder()
                .issueTime(Date.from(Instant.now()));
        if (issuer != null) {
            builder.issuer(issuer);
        }
        if (sub != null) {
            builder.subject(sub);
        }
        if (email != null) {
            builder.claim("email", email);
        }
        if (tenantId != null) {
            builder.claim("tenant_id", tenantId.toString());
        }
        if (role != null) {
            builder.claim("role", role);
        }
        if (exp != null) {
            builder.expirationTime(Date.from(exp));
        }
        if (nbf != null) {
            builder.notBeforeTime(Date.from(nbf));
        }
        if (customClaims != null) {
            customClaims.forEach(builder::claim);
        }
        return builder.build();
    }

    private static String toPem(String type, byte[] derBytes) {
        String encoded = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                .encodeToString(derBytes);
        return "-----BEGIN " + type + "-----\n" + encoded + "\n-----END " + type + "-----\n";
    }

    /**
     * Minimal DER encoder for a self-signed X.509 v3 certificate using SHA256withRSA.
     * Avoids internal sun.* APIs and external test-only dependencies.
     */
    private static byte[] buildSelfSignedX509CertificateDer(KeyPair keyPair, String commonName) throws Exception {
        // OID 1.2.840.113549.1.1.11 (sha256WithRSAEncryption)
        byte[] sha256WithRsaAlgId = derSequence(
                derOid(new byte[]{0x2A, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xF7, 0x0D, 0x01, 0x01, 0x0B}),
                derNull()
        );
        // OID 2.5.4.3 (commonName)
        byte[] name = derSequence(derSet(derSequence(
                derOid(new byte[]{0x55, 0x04, 0x03}),
                derUtf8String(commonName)
        )));
        Instant now = Instant.now();
        byte[] validity = derSequence(
                derUtcTime(now.minusSeconds(3600)),
                derUtcTime(now.plusSeconds(86400 * 30L))
        );
        byte[] version = derTagged(0, derInteger(BigInteger.valueOf(2)));
        byte[] serial = derInteger(BigInteger.ONE);
        byte[] spki = keyPair.getPublic().getEncoded();

        byte[] tbsCertificate = derSequence(
                version,
                serial,
                sha256WithRsaAlgId,
                name,
                validity,
                name,
                spki
        );

        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(keyPair.getPrivate());
        signer.update(tbsCertificate);
        byte[] signatureBytes = signer.sign();

        return derSequence(
                tbsCertificate,
                sha256WithRsaAlgId,
                derBitString(signatureBytes)
        );
    }

    private static byte[] derSequence(byte[]... items) {
        return derWrap(0x30, concat(items));
    }

    private static byte[] derSet(byte[]... items) {
        return derWrap(0x31, concat(items));
    }

    private static byte[] derTagged(int tagNumber, byte[] content) {
        return derWrap(0xA0 | tagNumber, content);
    }

    private static byte[] derOid(byte[] value) {
        return derWrap(0x06, value);
    }

    private static byte[] derNull() {
        return new byte[]{0x05, 0x00};
    }

    private static byte[] derInteger(BigInteger value) {
        return derWrap(0x02, value.toByteArray());
    }

    private static byte[] derUtf8String(String value) {
        return derWrap(0x0C, value.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] derUtcTime(Instant instant) {
        return derWrap(0x17, ASN1_UTC_TIME.format(instant).getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] derBitString(byte[] bytes) {
        byte[] content = new byte[bytes.length + 1];
        content[0] = 0; // unused bits
        System.arraycopy(bytes, 0, content, 1, bytes.length);
        return derWrap(0x03, content);
    }

    private static byte[] derWrap(int tag, byte[] content) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(tag);
        int len = content.length;
        if (len < 128) {
            out.write(len);
        } else {
            byte[] lenBytes = BigInteger.valueOf(len).toByteArray();
            int offset = (lenBytes[0] == 0) ? 1 : 0;
            int count = lenBytes.length - offset;
            out.write(0x80 | count);
            out.write(lenBytes, offset, count);
        }
        out.writeBytes(content);
        return out.toByteArray();
    }

    private static byte[] concat(byte[]... arrays) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] array : arrays) {
            out.writeBytes(array);
        }
        return out.toByteArray();
    }
}
