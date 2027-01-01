package com.invox.tenant.dto;

import com.invox.tenant.entity.AuditLog;
import com.invox.tenant.entity.AuditVisibility;

import java.time.Instant;
import java.util.UUID;

public record AdminAuditLogResponse(
        UUID id,
        UUID tenantId,
        String actorSub,
        String actorEmail,
        String action,
        String targetType,
        String targetId,
        AuditVisibility visibility,
        String beforeJson,
        String afterJson,
        String correlationId,
        Instant createdAt
) {
    public static AdminAuditLogResponse from(AuditLog log) {
        return new AdminAuditLogResponse(
                log.getId(),
                log.getTenantId(),
                log.getActorSub(),
                log.getActorEmail(),
                log.getAction(),
                log.getTargetType(),
                log.getTargetId(),
                log.getVisibility(),
                log.getBeforeJson(),
                log.getAfterJson(),
                log.getCorrelationId(),
                log.getCreatedAt()
        );
    }
}
