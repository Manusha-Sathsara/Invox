package com.invox.notification.storage;

import java.time.Instant;
import java.util.UUID;

public record StoredPdf(
        String artifactKey,
        UUID tenantId,
        byte[] content,
        String etag,
        Instant expiresAt,
        Instant createdAt
) {
}
