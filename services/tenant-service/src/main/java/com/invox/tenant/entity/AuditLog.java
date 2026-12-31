package com.invox.tenant.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

import java.time.Instant;
import java.util.UUID;

/**
 * Append-only audit log recording sensitive workspace, membership, ownership, and invitation events.
 * Intentionally omits Hibernate {@code @TenantId} because identity-only routes (workspace creation,
 * invitation acceptance/decline) append audit records before a workspace token exists; all reads
 * must explicitly filter by {@code tenantId}.
 */
@Entity
@Immutable
@Table(name = "audit_logs", schema = "tenant")
public class AuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "actor_sub", nullable = false, updatable = false, length = 128)
    private String actorSub;

    @Column(name = "actor_email", updatable = false, length = 255)
    private String actorEmail;

    @Column(name = "action", nullable = false, updatable = false, length = 64)
    private String action;

    @Column(name = "target_type", nullable = false, updatable = false, length = 48)
    private String targetType;

    @Column(name = "target_id", updatable = false, length = 128)
    private String targetId;

    @Column(name = "before_json", updatable = false, columnDefinition = "TEXT")
    private String beforeJson;

    @Column(name = "after_json", updatable = false, columnDefinition = "TEXT")
    private String afterJson;

    @Column(name = "correlation_id", updatable = false, length = 64)
    private String correlationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "visibility", nullable = false, updatable = false, length = 24)
    private AuditVisibility visibility = AuditVisibility.WORKSPACE;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected AuditLog() {
    }

    public AuditLog(
            UUID tenantId,
            String actorSub,
            String actorEmail,
            String action,
            String targetType,
            String targetId,
            String beforeJson,
            String afterJson,
            String correlationId
    ) {
        this(tenantId, actorSub, actorEmail, action, targetType, targetId, beforeJson, afterJson, correlationId, AuditVisibility.WORKSPACE);
    }

    public AuditLog(
            UUID tenantId,
            String actorSub,
            String actorEmail,
            String action,
            String targetType,
            String targetId,
            String beforeJson,
            String afterJson,
            String correlationId,
            AuditVisibility visibility
    ) {
        this.tenantId = tenantId;
        this.actorSub = actorSub;
        this.actorEmail = actorEmail;
        this.action = action;
        this.targetType = targetType;
        this.targetId = targetId;
        this.beforeJson = beforeJson;
        this.afterJson = afterJson;
        this.correlationId = correlationId;
        this.visibility = visibility != null ? visibility : AuditVisibility.WORKSPACE;
    }

    @PrePersist
    void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public String getActorSub() {
        return actorSub;
    }

    public String getActorEmail() {
        return actorEmail;
    }

    public String getAction() {
        return action;
    }

    public String getTargetType() {
        return targetType;
    }

    public String getTargetId() {
        return targetId;
    }

    public String getBeforeJson() {
        return beforeJson;
    }

    public String getAfterJson() {
        return afterJson;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public AuditVisibility getVisibility() {
        return visibility;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
