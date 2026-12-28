package com.invox.tenant.security;

import com.invox.security.InvoxPermission;
import com.invox.security.WorkspaceRole;
import com.invox.tenant.config.WorkspaceTokenProperties;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Mints short-lived RS256-signed {@code X-Workspace-Token} JWTs and publishes the
 * matching public JWK set. Fails closed at startup when no private key is supplied
 * and {@code generateEphemeralKey} is {@code false}.
 */
@Service
public class WorkspaceTokenService {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceTokenService.class);
    private static final String PEM_PRIVATE_KEY_BEGIN = "-----BEGIN PRIVATE KEY-----";
    private static final String PEM_PRIVATE_KEY_END = "-----END PRIVATE KEY-----";
    private static final int MIN_RSA_KEY_BITS = 2048;

    private final String issuer;
    private final long ttlSeconds;
    private final String keyId;
    private final RSAPrivateCrtKey privateKey;
    private final RSAPublicKey publicKey;
    private final String publicKeyPem;
    private final JWKSet jwkSet;

    public WorkspaceTokenService(WorkspaceTokenProperties properties) {
        if (properties == null) {
            throw new IllegalStateException("WorkspaceTokenProperties must not be null");
        }
        if (!hasText(properties.getIssuer())) {
            throw new IllegalStateException("invox.workspace-token.issuer must not be blank");
        }
        if (!hasText(properties.getKeyId())) {
            throw new IllegalStateException("invox.workspace-token.key-id must not be blank");
        }
        if (properties.getTtlSeconds() <= 0) {
            throw new IllegalStateException("invox.workspace-token.ttl-seconds must be positive");
        }

        this.issuer = properties.getIssuer().trim();
        this.ttlSeconds = properties.getTtlSeconds();
        this.keyId = properties.getKeyId().trim();

        KeyMaterial keyMaterial = loadKeyMaterial(properties);
        this.privateKey = keyMaterial.privateKey();
        this.publicKey = keyMaterial.publicKey();
        this.publicKeyPem = encodePublicKeyPem(this.publicKey);

        RSAKey publicJwk = new RSAKey.Builder(this.publicKey)
                .keyUse(KeyUse.SIGNATURE)
                .algorithm(JWSAlgorithm.RS256)
                .keyID(this.keyId)
                .build();
        this.jwkSet = new JWKSet(publicJwk);
    }

    public IssuedWorkspaceToken mint(
            String sub,
            String email,
            UUID tenantId,
            WorkspaceRole role,
            long membershipVersion
    ) {
        if (!hasText(sub)) {
            throw new IllegalArgumentException("Subject must not be blank");
        }
        if (tenantId == null) {
            throw new IllegalArgumentException("Tenant ID must not be null");
        }
        if (role == null) {
            throw new IllegalArgumentException("Workspace role must not be null");
        }

        Instant now = Instant.now();
        Instant expiresAt = now.plusSeconds(ttlSeconds);

        JWTClaimsSet.Builder claimsBuilder = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .subject(sub)
                .claim("tenant_id", tenantId.toString())
                .claim("role", role.name())
                .claim("membership_ver", membershipVersion)
                .claim("perms", List.copyOf(InvoxPermission.authoritiesForRole(role)))
                .issueTime(Date.from(now))
                .expirationTime(Date.from(expiresAt));

        if (hasText(email)) {
            claimsBuilder.claim("email", email);
        }

        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256)
                .type(JOSEObjectType.JWT)
                .keyID(keyId)
                .build();

        SignedJWT jwt = new SignedJWT(header, claimsBuilder.build());
        try {
            jwt.sign(new RSASSASigner(privateKey));
        } catch (JOSEException ex) {
            throw new IllegalStateException("Failed to sign workspace token", ex);
        }
        return new IssuedWorkspaceToken(jwt.serialize(), ttlSeconds);
    }

    public String getIssuer() {
        return issuer;
    }

    public String getPublicKeyPem() {
        return publicKeyPem;
    }

    public Map<String, Object> getPublicJwkSetJson() {
        return jwkSet.toPublicJWKSet().toJSONObject();
    }

    private static KeyMaterial loadKeyMaterial(WorkspaceTokenProperties properties) {
        if (hasText(properties.getPrivateKeyPem())) {
            RSAPrivateCrtKey priv = parsePrivateKeyPem(properties.getPrivateKeyPem());
            return new KeyMaterial(priv, derivePublicKey(priv));
        }
        if (hasText(properties.getPrivateKeyPath())) {
            String pem = readKeyFile(properties.getPrivateKeyPath());
            RSAPrivateCrtKey priv = parsePrivateKeyPem(pem);
            return new KeyMaterial(priv, derivePublicKey(priv));
        }
        if (properties.isGenerateEphemeralKey()) {
            log.warn("Generating ephemeral 2048-bit RSA keypair for X-Workspace-Token signing (local-dev/test only)");
            return generateEphemeralKeyPair();
        }
        throw new IllegalStateException(
                "Workspace token private key is not configured. Set invox.workspace-token.private-key-pem "
                        + "or invox.workspace-token.private-key-path (generate-ephemeral-key is false)."
        );
    }

    private static String readKeyFile(String rawPath) {
        final Path path;
        try {
            path = Path.of(rawPath.trim());
        } catch (InvalidPathException ex) {
            throw new IllegalStateException("Invalid invox.workspace-token.private-key-path", ex);
        }
        if (!Files.isRegularFile(path)) {
            throw new IllegalStateException("invox.workspace-token.private-key-path does not point to a regular file");
        }
        try {
            return Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read invox.workspace-token.private-key-path", ex);
        }
    }

    private static RSAPrivateCrtKey parsePrivateKeyPem(String rawPem) {
        String pem = rawPem.trim();
        if (!pem.startsWith(PEM_PRIVATE_KEY_BEGIN) || !pem.endsWith(PEM_PRIVATE_KEY_END)) {
            throw new IllegalStateException(
                    "Unsupported private key PEM format: expected PKCS#8 PRIVATE KEY block"
            );
        }
        String body = pem.substring(PEM_PRIVATE_KEY_BEGIN.length(), pem.length() - PEM_PRIVATE_KEY_END.length());
        if (body.contains("-----BEGIN ") || body.contains("-----END ")) {
            throw new IllegalStateException("Private key PEM must contain exactly one block");
        }
        String base64 = body.replaceAll("\\s+", "");
        if (base64.isEmpty()) {
            throw new IllegalStateException("Private key PEM is empty");
        }
        final byte[] der;
        try {
            der = Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("Invalid Base64 content in private key PEM", ex);
        }
        try {
            PrivateKey key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
            if (!(key instanceof RSAPrivateCrtKey rsaPrivateKey)) {
                throw new IllegalStateException("Workspace token private key must be an RSA CRT private key");
            }
            if (rsaPrivateKey.getModulus().bitLength() < MIN_RSA_KEY_BITS) {
                throw new IllegalStateException("Workspace token RSA key must be at least 2048 bits");
            }
            return rsaPrivateKey;
        } catch (NoSuchAlgorithmException | InvalidKeySpecException ex) {
            throw new IllegalStateException("Failed to parse PKCS#8 RSA private key PEM", ex);
        }
    }

    private static RSAPublicKey derivePublicKey(RSAPrivateCrtKey privateKey) {
        try {
            PublicKey pub = KeyFactory.getInstance("RSA")
                    .generatePublic(new RSAPublicKeySpec(privateKey.getModulus(), privateKey.getPublicExponent()));
            return (RSAPublicKey) pub;
        } catch (NoSuchAlgorithmException | InvalidKeySpecException ex) {
            throw new IllegalStateException("Failed to derive RSA public key from private key", ex);
        }
    }

    private static KeyMaterial generateEphemeralKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(MIN_RSA_KEY_BITS);
            KeyPair pair = generator.generateKeyPair();
            return new KeyMaterial((RSAPrivateCrtKey) pair.getPrivate(), (RSAPublicKey) pair.getPublic());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("RSA algorithm unavailable", ex);
        }
    }

    private static String encodePublicKeyPem(RSAPublicKey publicKey) {
        String base64 = Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(publicKey.getEncoded());
        return "-----BEGIN PUBLIC KEY-----\n" + base64 + "\n-----END PUBLIC KEY-----";
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private record KeyMaterial(RSAPrivateCrtKey privateKey, RSAPublicKey publicKey) {
    }

    public record IssuedWorkspaceToken(String token, long expiresIn) {
    }
}
