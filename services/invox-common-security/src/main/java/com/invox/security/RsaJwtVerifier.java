package com.invox.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.X509EncodedKeySpec;
import java.text.ParseException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Fail-closed RS256 JWT verifier supporting SPKI public key PEMs, X.509 certificate PEMs
 * (such as WSO2 APIM certificates), filesystem PEM paths, and cached HTTP(S) JWKS endpoints.
 * Embedded JWS key headers ({@code jwk}, {@code jku}, {@code x5u}, {@code x5c}) are ignored.
 */
public final class RsaJwtVerifier {

    private static final String PEM_PUBLIC_KEY_BEGIN = "-----BEGIN PUBLIC KEY-----";
    private static final String PEM_PUBLIC_KEY_END = "-----END PUBLIC KEY-----";
    private static final String PEM_CERT_BEGIN = "-----BEGIN CERTIFICATE-----";
    private static final String PEM_CERT_END = "-----END CERTIFICATE-----";

    private static final Duration JWKS_HTTP_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration JWKS_MIN_REFRESH_INTERVAL = Duration.ofSeconds(30);
    private static final int MAX_JWKS_RESPONSE_BYTES = 1024 * 1024;

    private final String tokenName;
    private final String expectedIssuer;
    private final String expectedAudience;
    private final String headerName;
    private final long clockSkewSeconds;
    private final RSAPublicKey staticPublicKey;
    private final JwksClient jwksClient;

    public RsaJwtVerifier(String tokenName, InvoxSecurityProperties.TokenSource source, long clockSkewSeconds) {
        if (!hasText(tokenName)) {
            throw new IllegalStateException("Token name must not be blank");
        }
        if (source == null) {
            throw new IllegalStateException("TokenSource configuration is required for " + tokenName);
        }
        if (clockSkewSeconds < 0) {
            throw new IllegalStateException("Clock skew must be non-negative for " + tokenName);
        }
        if (!hasText(source.getIssuer())) {
            throw new IllegalStateException("Issuer must be configured for " + tokenName);
        }

        URI parsedJwksUri = null;
        if (hasText(source.getJwksUri())) {
            parsedJwksUri = parseAndValidateJwksUri(source.getJwksUri(), tokenName);
        }

        boolean hasPem = hasText(source.getPublicKeyPem());
        boolean hasPath = hasText(source.getPublicKeyPath());
        boolean hasJwks = parsedJwksUri != null;
        if (!hasPem && !hasPath && !hasJwks) {
            throw new IllegalStateException(
                    "At least one key source (publicKeyPem, publicKeyPath, or jwksUri) must be configured for " + tokenName
            );
        }

        this.tokenName = tokenName;
        this.expectedIssuer = source.getIssuer();
        this.expectedAudience = hasText(source.getExpectedAudience()) ? source.getExpectedAudience().trim() : null;
        this.headerName = source.getHeaderName();
        this.clockSkewSeconds = clockSkewSeconds;

        if (hasPem) {
            this.staticPublicKey = parsePublicKeyPem(source.getPublicKeyPem(), tokenName);
            this.jwksClient = null;
        } else if (hasPath) {
            this.staticPublicKey = loadPublicKeyFromPath(source.getPublicKeyPath(), tokenName);
            this.jwksClient = null;
        } else {
            if (source.getJwksCacheSeconds() <= 0) {
                throw new IllegalStateException("jwksCacheSeconds must be positive for " + tokenName);
            }
            this.staticPublicKey = null;
            this.jwksClient = new JwksClient(
                    tokenName,
                    parsedJwksUri,
                    Duration.ofSeconds(source.getJwksCacheSeconds()),
                    JWKS_MIN_REFRESH_INTERVAL
            );
        }
    }

    public String getHeaderName() {
        return headerName;
    }

    public JWTClaimsSet verify(String rawJwt) {
        if (!hasText(rawJwt)) {
            throw new JwtVerificationException("Missing or blank " + tokenName);
        }

        final SignedJWT signedJwt;
        try {
            signedJwt = SignedJWT.parse(rawJwt);
        } catch (ParseException ex) {
            throw new JwtVerificationException("Malformed JWT for " + tokenName);
        }

        JWSAlgorithm algorithm = signedJwt.getHeader().getAlgorithm();
        if (!JWSAlgorithm.RS256.equals(algorithm)) {
            throw new JwtVerificationException("Disallowed JWS algorithm for " + tokenName + ": expected RS256");
        }

        verifySignature(signedJwt);

        final JWTClaimsSet claims;
        try {
            claims = signedJwt.getJWTClaimsSet();
        } catch (ParseException ex) {
            throw new JwtVerificationException("Unparseable JWT claims for " + tokenName);
        }

        String issuer = claims.getIssuer();
        if (!expectedIssuer.equals(issuer)) {
            throw new JwtVerificationException("Issuer mismatch for " + tokenName);
        }

        if (expectedAudience != null) {
            List<String> audiences = claims.getAudience();
            if (audiences == null || !audiences.contains(expectedAudience)) {
                throw new JwtVerificationException("Token audience is invalid");
            }
        }

        Instant now = Instant.now();
        Date expiration = claims.getExpirationTime();
        if (expiration == null) {
            throw new JwtVerificationException("Missing exp claim for " + tokenName);
        }
        if (expiration.toInstant().isBefore(now.minusSeconds(clockSkewSeconds))) {
            throw new JwtVerificationException("Expired " + tokenName);
        }

        Date notBefore = claims.getNotBeforeTime();
        if (notBefore != null && notBefore.toInstant().isAfter(now.plusSeconds(clockSkewSeconds))) {
            throw new JwtVerificationException("Token not yet valid for " + tokenName);
        }

        String subject = claims.getSubject();
        if (!hasText(subject)) {
            throw new JwtVerificationException("Missing or blank sub claim for " + tokenName);
        }

        return claims;
    }

    private void verifySignature(SignedJWT signedJwt) {
        if (staticPublicKey != null) {
            if (!verifyWithKey(signedJwt, staticPublicKey)) {
                throw new JwtVerificationException("Invalid RS256 signature for " + tokenName);
            }
            return;
        }
        List<RSAPublicKey> candidates = jwksClient.resolveCandidateKeys(signedJwt.getHeader().getKeyID());
        for (RSAPublicKey candidate : candidates) {
            if (verifyWithKey(signedJwt, candidate)) {
                return;
            }
        }
        throw new JwtVerificationException("Invalid RS256 signature or unknown key ID for " + tokenName);
    }

    private boolean verifyWithKey(SignedJWT signedJwt, RSAPublicKey publicKey) {
        try {
            return signedJwt.verify(new RSASSAVerifier(publicKey));
        } catch (JOSEException ex) {
            throw new JwtVerificationException("Failed to verify RS256 signature for " + tokenName, ex);
        }
    }

    private static URI parseAndValidateJwksUri(String rawUri, String tokenName) {
        final URI uri;
        try {
            uri = URI.create(rawUri.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("Invalid jwksUri for " + tokenName, ex);
        }
        String scheme = uri.getScheme();
        if (scheme == null) {
            throw new IllegalStateException("jwksUri must use http or https scheme for " + tokenName);
        }
        String normalizedScheme = scheme.toLowerCase(Locale.ROOT);
        if (!"http".equals(normalizedScheme) && !"https".equals(normalizedScheme)) {
            throw new IllegalStateException("jwksUri must use http or https scheme for " + tokenName);
        }
        if (!hasText(uri.getHost())) {
            throw new IllegalStateException("jwksUri must include a host for " + tokenName);
        }
        return uri;
    }

    private static RSAPublicKey loadPublicKeyFromPath(String rawPath, String tokenName) {
        final Path path;
        try {
            path = Path.of(rawPath.trim());
        } catch (InvalidPathException ex) {
            throw new IllegalStateException("Invalid publicKeyPath for " + tokenName, ex);
        }
        if (!Files.isRegularFile(path)) {
            throw new IllegalStateException("publicKeyPath does not point to a regular file for " + tokenName);
        }
        try {
            String pem = Files.readString(path, StandardCharsets.UTF_8);
            return parsePublicKeyPem(pem, tokenName);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read publicKeyPath for " + tokenName, ex);
        }
    }

    private static RSAPublicKey parsePublicKeyPem(String rawPem, String tokenName) {
        String pem = rawPem.trim();
        if (pem.startsWith(PEM_CERT_BEGIN) && pem.endsWith(PEM_CERT_END)) {
            return parseX509CertificatePem(pem, tokenName);
        }
        if (pem.startsWith(PEM_PUBLIC_KEY_BEGIN) && pem.endsWith(PEM_PUBLIC_KEY_END)) {
            return parseSpkiPublicKeyPem(pem, tokenName);
        }
        throw new IllegalStateException(
                "Unsupported PEM format for " + tokenName + ": expected X.509 PUBLIC KEY or CERTIFICATE"
        );
    }

    private static RSAPublicKey parseX509CertificatePem(String pem, String tokenName) {
        String inner = extractSingleBlockBody(pem, PEM_CERT_BEGIN, PEM_CERT_END, tokenName);
        if (inner.isEmpty()) {
            throw new IllegalStateException("Empty X.509 certificate PEM for " + tokenName);
        }
        try {
            CertificateFactory factory = CertificateFactory.getInstance("X.509");
            Certificate certificate = factory.generateCertificate(
                    new ByteArrayInputStream(pem.getBytes(StandardCharsets.UTF_8))
            );
            PublicKey publicKey = certificate.getPublicKey();
            if (!(publicKey instanceof RSAPublicKey rsaPublicKey)) {
                throw new IllegalStateException("X.509 certificate public key is not RSA for " + tokenName);
            }
            return rsaPublicKey;
        } catch (CertificateException ex) {
            throw new IllegalStateException("Failed to parse X.509 certificate PEM for " + tokenName, ex);
        }
    }

    private static RSAPublicKey parseSpkiPublicKeyPem(String pem, String tokenName) {
        String base64Body = extractSingleBlockBody(pem, PEM_PUBLIC_KEY_BEGIN, PEM_PUBLIC_KEY_END, tokenName)
                .replaceAll("\\s+", "");
        if (base64Body.isEmpty()) {
            throw new IllegalStateException("Empty RSA public key PEM for " + tokenName);
        }
        final byte[] derBytes;
        try {
            derBytes = Base64.getDecoder().decode(base64Body);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("Invalid Base64 content in public key PEM for " + tokenName, ex);
        }
        try {
            PublicKey publicKey = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(derBytes));
            if (!(publicKey instanceof RSAPublicKey rsaPublicKey)) {
                throw new IllegalStateException("Public key is not RSA for " + tokenName);
            }
            return rsaPublicKey;
        } catch (InvalidKeySpecException | java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException("Failed to parse RSA SPKI public key PEM for " + tokenName, ex);
        }
    }

    private static String extractSingleBlockBody(String pem, String beginMarker, String endMarker, String tokenName) {
        String body = pem.substring(beginMarker.length(), pem.length() - endMarker.length());
        if (body.contains("-----BEGIN ") || body.contains("-----END ")) {
            throw new IllegalStateException("PEM must contain exactly one block for " + tokenName);
        }
        return body.trim();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static final class JwksClient {

        private final String tokenName;
        private final URI jwksUri;
        private final long cacheTtlNanos;
        private final long minRefreshIntervalNanos;
        private final HttpClient httpClient;

        private volatile JwksSnapshot snapshot;
        private boolean hasForcedRefreshAttempt;
        private long lastForcedRefreshAttemptNanos;
        private boolean hasFailure;
        private long lastFailureNanos;

        private JwksClient(String tokenName, URI jwksUri, Duration cacheTtl, Duration minRefreshInterval) {
            this.tokenName = tokenName;
            this.jwksUri = jwksUri;
            this.cacheTtlNanos = cacheTtl.toNanos();
            this.minRefreshIntervalNanos = minRefreshInterval.toNanos();
            this.httpClient = HttpClient.newBuilder()
                    .connectTimeout(JWKS_HTTP_TIMEOUT)
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build();
        }

        private List<RSAPublicKey> resolveCandidateKeys(String kid) {
            JwksSnapshot current = this.snapshot;
            long nowNanos = System.nanoTime();
            if (current == null || current.isExpired(nowNanos, cacheTtlNanos)) {
                current = refreshForCacheMiss(nowNanos, kid);
                if (current == null || current.isExpired(System.nanoTime(), cacheTtlNanos)) {
                    throw new JwtVerificationException("JWKS cache unavailable or expired for " + tokenName);
                }
            }

            if (hasText(kid)) {
                List<RSAPublicKey> matching = current.keysByKid().get(kid);
                if (matching != null && !matching.isEmpty()) {
                    return matching;
                }
                JwksSnapshot refreshed = refreshForUnknownKid(current);
                if (refreshed != current) {
                    List<RSAPublicKey> afterRefresh = refreshed.keysByKid().get(kid);
                    if (afterRefresh != null && !afterRefresh.isEmpty()) {
                        return afterRefresh;
                    }
                }
                return List.of();
            }

            return current.allKeys();
        }

        private synchronized JwksSnapshot refreshForCacheMiss(long requestNanos, String kid) {
            JwksSnapshot current = this.snapshot;
            if (current != null && !current.isExpired(requestNanos, cacheTtlNanos)) {
                return current;
            }
            if (hasFailure && (requestNanos - lastFailureNanos) < minRefreshIntervalNanos) {
                throw new JwtVerificationException("JWKS endpoint in failure cooldown for " + tokenName);
            }
            JwksSnapshot fetched = fetchAndStore(requestNanos);
            // If a fresh cold-start/post-TTL fetch already lacks kid, start the unknown-kid cooldown immediately.
            if (hasText(kid) && isMissingKid(fetched, kid)) {
                hasForcedRefreshAttempt = true;
                lastForcedRefreshAttemptNanos = fetched.fetchedAtNanos();
            }
            return fetched;
        }

        private static boolean isMissingKid(JwksSnapshot snapshot, String kid) {
            List<RSAPublicKey> matching = snapshot.keysByKid().get(kid);
            return matching == null || matching.isEmpty();
        }

        private synchronized JwksSnapshot refreshForUnknownKid(JwksSnapshot observed) {
            JwksSnapshot current = this.snapshot;
            if (current != null && current != observed) {
                return current;
            }
            long nowNanos = System.nanoTime();
            // Throttle unknown-kid refreshes so forged random kids cannot flood the JWKS endpoint.
            if (hasForcedRefreshAttempt && (nowNanos - lastForcedRefreshAttemptNanos) < minRefreshIntervalNanos) {
                return observed;
            }
            hasForcedRefreshAttempt = true;
            lastForcedRefreshAttemptNanos = nowNanos;
            return fetchAndStore(nowNanos);
        }

        private JwksSnapshot fetchAndStore(long attemptNanos) {
            HttpRequest request = HttpRequest.newBuilder(jwksUri)
                    .GET()
                    .timeout(JWKS_HTTP_TIMEOUT)
                    .header("Accept", "application/json")
                    .build();
            // sendAsync + timed get enforces a total deadline across both headers and body transfer.
            CompletableFuture<HttpResponse<String>> future =
                    httpClient.sendAsync(request, boundedUtf8BodyHandler());
            try {
                HttpResponse<String> response = future.get(JWKS_HTTP_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
                if (response.statusCode() != 200) {
                    recordFailure(attemptNanos);
                    throw new JwtVerificationException(
                            "JWKS fetch returned HTTP " + response.statusCode() + " for " + tokenName
                    );
                }
                JwksSnapshot parsed = parseSnapshot(response.body(), System.nanoTime());
                this.snapshot = parsed;
                this.hasFailure = false;
                return parsed;
            } catch (TimeoutException ex) {
                future.cancel(true);
                recordFailure(attemptNanos);
                throw new JwtVerificationException("Timed out fetching JWKS for " + tokenName);
            } catch (InterruptedException ex) {
                future.cancel(true);
                Thread.currentThread().interrupt();
                recordFailure(attemptNanos);
                throw new JwtVerificationException("Interrupted while fetching JWKS for " + tokenName);
            } catch (ExecutionException ex) {
                future.cancel(true);
                recordFailure(attemptNanos);
                throw new JwtVerificationException("Failed to fetch JWKS for " + tokenName);
            } catch (ParseException | JOSEException ex) {
                recordFailure(attemptNanos);
                throw new JwtVerificationException("Failed to parse JWKS for " + tokenName);
            }
        }

        private void recordFailure(long attemptNanos) {
            this.hasFailure = true;
            this.lastFailureNanos = attemptNanos;
        }

        private static HttpResponse.BodyHandler<String> boundedUtf8BodyHandler() {
            return responseInfo -> responseInfo.statusCode() == 200
                    ? new BoundedUtf8BodySubscriber(MAX_JWKS_RESPONSE_BYTES)
                    : HttpResponse.BodySubscribers.replacing("");
        }

        private static final class BoundedUtf8BodySubscriber implements HttpResponse.BodySubscriber<String> {

            private final int maxBytes;
            private final CompletableFuture<String> body = new CompletableFuture<>();
            private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            private Flow.Subscription subscription;
            private boolean failed;

            private BoundedUtf8BodySubscriber(int maxBytes) {
                this.maxBytes = maxBytes;
            }

            @Override
            public CompletionStage<String> getBody() {
                return body;
            }

            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                this.subscription = subscription;
                subscription.request(1);
            }

            @Override
            public void onNext(List<ByteBuffer> buffers) {
                if (failed) {
                    return;
                }
                for (ByteBuffer buf : buffers) {
                    int remaining = buf.remaining();
                    if (remaining > maxBytes - buffer.size()) {
                        failed = true;
                        subscription.cancel();
                        body.completeExceptionally(new IOException("JWKS response exceeds maximum allowed size"));
                        return;
                    }
                    byte[] chunk = new byte[remaining];
                    buf.get(chunk);
                    buffer.write(chunk, 0, remaining);
                }
                subscription.request(1);
            }

            @Override
            public void onError(Throwable throwable) {
                if (!failed) {
                    failed = true;
                    body.completeExceptionally(throwable);
                }
            }

            @Override
            public void onComplete() {
                if (!failed) {
                    body.complete(buffer.toString(StandardCharsets.UTF_8));
                }
            }
        }

        private static JwksSnapshot parseSnapshot(String json, long fetchedAtNanos)
                throws ParseException, JOSEException {
            JWKSet jwkSet = JWKSet.parse(json);
            Map<String, List<RSAPublicKey>> byKid = new HashMap<>();
            List<RSAPublicKey> all = new ArrayList<>();

            for (JWK jwk : jwkSet.getKeys()) {
                if (!(jwk instanceof RSAKey rsaKey)) {
                    continue;
                }
                if (rsaKey.getKeyUse() != null && !KeyUse.SIGNATURE.equals(rsaKey.getKeyUse())) {
                    continue;
                }
                if (rsaKey.getAlgorithm() != null && !JWSAlgorithm.RS256.equals(rsaKey.getAlgorithm())) {
                    continue;
                }
                RSAPublicKey publicKey = rsaKey.toRSAPublicKey();
                all.add(publicKey);
                if (hasText(rsaKey.getKeyID())) {
                    byKid.computeIfAbsent(rsaKey.getKeyID(), ignored -> new ArrayList<>()).add(publicKey);
                }
            }

            Map<String, List<RSAPublicKey>> immutableByKid = new HashMap<>(byKid.size());
            byKid.forEach((kid, keys) -> immutableByKid.put(kid, List.copyOf(keys)));
            return new JwksSnapshot(
                    Collections.unmodifiableMap(immutableByKid),
                    List.copyOf(all),
                    fetchedAtNanos
            );
        }
    }

    private record JwksSnapshot(
            Map<String, List<RSAPublicKey>> keysByKid,
            List<RSAPublicKey> allKeys,
            long fetchedAtNanos
    ) {
        private boolean isExpired(long nowNanos, long ttlNanos) {
            return (nowNanos - fetchedAtNanos) >= ttlNanos;
        }
    }
}
