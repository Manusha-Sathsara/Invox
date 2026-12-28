package com.invox.notification.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/**
 * Intentionally omits Hibernate {@code @TenantId} because background queue workers store artifacts
 * outside HTTP {@code TenantContext}. All loads explicitly require a verified non-null, non-nil
 * {@code tenantId}.
 */
@Entity
@Table(name = "pdf_artifacts", schema = "notification")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PdfArtifact {

    @Id
    @Column(name = "artifact_key", nullable = false, length = 255)
    private String artifactKey;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "content", nullable = false, columnDefinition = "BYTEA")
    private byte[] content;

    @Column(name = "etag", nullable = false, length = 64)
    private String etag;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
