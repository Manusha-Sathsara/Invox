package com.invox.invoice.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.invox.invoice.dto.InvoiceResponse;
import com.invox.invoice.dto.RecordPaymentRequest;
import com.invox.invoice.exception.ConflictException;
import com.invox.security.TenantContext;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class PaymentIdempotencyService {

    private static final UUID NIL_TENANT = new UUID(0L, 0L);
    private static final int MAX_KEY_LENGTH = 128;

    private static final String FIND_SQL =
            "SELECT request_hash, response_json, status_code FROM invoice.idempotency_keys "
                    + "WHERE tenant_id = ? AND idempotency_key = ?";

    private static final String INSERT_SQL =
            "INSERT INTO invoice.idempotency_keys "
                    + "(tenant_id, idempotency_key, request_hash, response_json, status_code, created_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?)";

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public String normalizeKey(String rawKey) {
        if (rawKey == null) {
            return null;
        }
        String trimmed = rawKey.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("Idempotency-Key header must not be blank");
        }
        if (trimmed.length() > MAX_KEY_LENGTH) {
            throw new IllegalArgumentException("Idempotency-Key header must be at most 128 characters");
        }
        return trimmed;
    }

    public String hashRequest(UUID invoiceId, RecordPaymentRequest request) {
        String amount = request.getAmount().setScale(2, RoundingMode.UNNECESSARY).toPlainString();
        String method = request.getPaymentMethod() != null ? request.getPaymentMethod().trim() : "";
        String ref = request.getTransactionRef() != null ? request.getTransactionRef().trim() : "";
        String canonical = invoiceId + "|" + amount + "|" + method + "|" + ref;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }

    public Optional<InvoiceResponse> findExisting(String key, String requestHash) {
        UUID tenantId = requireTenantId();
        List<StoredResponse> rows = jdbcTemplate.query(
                FIND_SQL,
                (rs, rowNum) -> new StoredResponse(
                        rs.getString("request_hash"),
                        rs.getString("response_json"),
                        rs.getInt("status_code")
                ),
                tenantId,
                key
        );
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        StoredResponse existing = rows.getFirst();
        if (!existing.requestHash().equals(requestHash)) {
            throw new ConflictException("Idempotency-Key has already been used with a different request payload");
        }
        return Optional.of(deserialize(existing.responseJson()));
    }

    public void store(String key, String requestHash, InvoiceResponse response, int statusCode) {
        UUID tenantId = requireTenantId();
        String json = serialize(response);
        try {
            jdbcTemplate.update(
                    INSERT_SQL,
                    tenantId,
                    key,
                    requestHash,
                    json,
                    statusCode,
                    Timestamp.from(Instant.now())
            );
        } catch (DuplicateKeyException ex) {
            throw new ConflictException("Idempotency-Key has already been used concurrently");
        }
    }

    private String serialize(InvoiceResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize idempotency response", ex);
        }
    }

    private InvoiceResponse deserialize(String json) {
        try {
            return objectMapper.readValue(json, InvoiceResponse.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize stored idempotency response", ex);
        }
    }

    private static UUID requireTenantId() {
        UUID tenantId = TenantContext.getTenantId();
        if (tenantId == null || NIL_TENANT.equals(tenantId)) {
            throw new IllegalStateException("TenantContext not set");
        }
        return tenantId;
    }

    private record StoredResponse(String requestHash, String responseJson, int statusCode) {
    }
}
