package com.invox.tenant.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.invox.security.CorrelationIdFilter;
import com.invox.tenant.dto.AuditLogResponse;
import com.invox.tenant.entity.AuditLog;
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
import java.util.UUID;

@Service
public class AuditLogService {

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
                correlationId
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
