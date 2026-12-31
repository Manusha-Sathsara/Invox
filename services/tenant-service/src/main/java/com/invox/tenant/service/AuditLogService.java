package com.invox.tenant.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.invox.security.CorrelationIdFilter;
import com.invox.tenant.dto.AdminAuditLogResponse;
import com.invox.tenant.dto.AuditLogResponse;
import com.invox.tenant.entity.AuditLog;
import com.invox.tenant.entity.AuditVisibility;
import com.invox.tenant.repository.AuditLogRepository;
import jakarta.persistence.criteria.Predicate;
import org.slf4j.MDC;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Service
public class AuditLogService {

    private static final Set<String> PLATFORM_REDACTED_FIELDS = Set.of(
            "bankInstructions",
            "taxId",
            "address",
            "logoUrl"
    );

    private final AuditLogRepository auditLogRepository;
    private final ObjectMapper objectMapper;

    public AuditLogService(AuditLogRepository auditLogRepository, ObjectMapper objectMapper) {
        this.auditLogRepository = auditLogRepository;
        this.objectMapper = objectMapper;
    }

    public void record(
            UUID tenantId,
            String actorSub,
            String actorEmail,
            String action,
            String targetType,
            String targetId,
            Object beforeState,
            Object afterState
    ) {
        record(tenantId, actorSub, actorEmail, action, targetType, targetId, beforeState, afterState, AuditVisibility.WORKSPACE);
    }

    public void record(
            UUID tenantId,
            String actorSub,
            String actorEmail,
            String action,
            String targetType,
            String targetId,
            Object beforeState,
            Object afterState,
            AuditVisibility visibility
    ) {
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        AuditLog entry = new AuditLog(
                tenantId,
                actorSub,
                actorEmail,
                action,
                targetType,
                targetId,
                toJson(beforeState),
                toJson(afterState),
                correlationId,
                visibility
        );
        auditLogRepository.save(entry);
    }

    @Transactional(readOnly = true)
    public Page<AuditLogResponse> findForTenant(
            UUID tenantId,
            String action,
            String actorSub,
            Instant from,
            Instant to,
            Pageable pageable
    ) {
        if (tenantId == null) {
            throw new IllegalStateException("TenantContext tenantId is required");
        }
        Specification<AuditLog> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("tenantId"), tenantId));
            // Internal PLATFORM_ONLY notes must never leak into workspace audit views.
            predicates.add(cb.equal(root.get("visibility"), AuditVisibility.WORKSPACE));
            if (hasText(action)) {
                predicates.add(cb.equal(root.get("action"), action.trim()));
            }
            if (hasText(actorSub)) {
                predicates.add(cb.equal(root.get("actorSub"), actorSub.trim()));
            }
            if (from != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), from));
            }
            if (to != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("createdAt"), to));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return auditLogRepository.findAll(spec, pageable).map(AuditLogResponse::from);
    }

    @Transactional(readOnly = true)
    public Page<AdminAuditLogResponse> findForPlatform(
            UUID tenantId,
            String action,
            String actor,
            AuditVisibility visibility,
            Pageable pageable
    ) {
        Specification<AuditLog> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (tenantId != null) {
                predicates.add(cb.equal(root.get("tenantId"), tenantId));
            }
            if (hasText(action)) {
                predicates.add(cb.equal(root.get("action"), action.trim()));
            }
            if (hasText(actor)) {
                String trimmed = actor.trim();
                String pattern = "%" + trimmed.toLowerCase(Locale.ROOT) + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(cb.coalesce(root.get("actorEmail"), "")), pattern),
                        cb.equal(root.get("actorSub"), trimmed)
                ));
            }
            if (visibility != null) {
                predicates.add(cb.equal(root.get("visibility"), visibility));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return auditLogRepository.findAll(spec, pageable).map(log -> new AdminAuditLogResponse(
                log.getId(),
                log.getTenantId(),
                log.getActorSub(),
                log.getActorEmail(),
                log.getAction(),
                log.getTargetType(),
                log.getTargetId(),
                log.getVisibility(),
                redactSensitiveSnapshot(log.getBeforeJson()),
                redactSensitiveSnapshot(log.getAfterJson()),
                log.getCorrelationId(),
                log.getCreatedAt()
        ));
    }

    private String redactSensitiveSnapshot(String rawJson) {
        if (!hasText(rawJson)) {
            return rawJson;
        }
        try {
            JsonNode tree = objectMapper.readTree(rawJson);
            stripSensitiveFields(tree);
            return objectMapper.writeValueAsString(tree);
        } catch (JsonProcessingException ex) {
            return null;
        }
    }

    private static void stripSensitiveFields(JsonNode node) {
        if (node == null) {
            return;
        }
        if (node instanceof ObjectNode obj) {
            for (String field : PLATFORM_REDACTED_FIELDS) {
                obj.remove(field);
            }
            obj.elements().forEachRemaining(AuditLogService::stripSensitiveFields);
        } else if (node.isArray()) {
            node.elements().forEachRemaining(AuditLogService::stripSensitiveFields);
        }
    }

    private String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize audit log payload", ex);
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
