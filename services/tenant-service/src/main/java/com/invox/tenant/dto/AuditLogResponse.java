package com.invox.tenant.dto;

import com.invox.tenant.entity.AuditLog;

import java.time.Instant;
import java.util.UUID;

public record AuditLogResponse(
        UUID id,
        UUID tenantId,
        String actorSub,
        String actorEmail,
        String action,
        String targetType,
        String targetId,
        String beforeJson,
        String afterJson,
        String correlationId,
        Instant createdAt
) {
    public static AuditLogResponse from(AuditLog log) {
        return new AuditLogResponse(
                log.getId(),
                log.getTenantId(),
                log.getActorSub(),
                log.getActorEmail(),
                log.getAction(),
                log.getTargetType(),
                log.getTargetId(),
                log.getBeforeJson(),
                log.getAfterJson(),
                log.getCorrelationId(),
                log.getCreatedAt()
        );
    }
}
