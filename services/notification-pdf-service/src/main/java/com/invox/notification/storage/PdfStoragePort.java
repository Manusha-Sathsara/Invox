package com.invox.notification.storage;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Swappable binary storage port for rendered PDF artifacts (default: PostgreSQL BYTEA table;
 * swap cleanly for Azure Blob Storage or S3 without changing queue/worker logic).
 */
public interface PdfStoragePort {

    void store(UUID tenantId, String key, byte[] content, String etag, Instant expiresAt);

    Optional<StoredPdf> load(UUID tenantId, String key);
}
