package com.invox.notification.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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
 * Intentionally omits Hibernate {@code @TenantId} because background queue workers and lease
 * sweepers claim rows across all tenants outside HTTP {@code TenantContext}. All user-facing
 * queries explicitly filter by a verified non-null, non-nil {@code tenantId}.
 */
@Entity
@Table(name = "pdf_jobs", schema = "notification")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PdfJob {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "invoice_id", nullable = false, updatable = false)
    private UUID invoiceId;

    @Column(name = "invoice_version", nullable = false, updatable = false)
    private Long invoiceVersion;

    @Column(name = "invoice_snapshot_json", nullable = false, columnDefinition = "TEXT")
    private String invoiceSnapshotJson;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private PdfJobStatus status;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts;

    @Column(name = "locked_by", length = 64)
    private String lockedBy;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "next_run_at", nullable = false)
    private Instant nextRunAt;

    @Column(name = "artifact_key", length = 255)
    private String artifactKey;

    @Column(name = "etag", length = 64)
    private String etag;

    @Column(name = "size_bytes")
    private Long sizeBytes;

    @Column(name = "last_error", length = 1000)
    private String lastError;

    @Column(name = "requested_by_sub", nullable = false, length = 128)
    private String requestedBySub;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
