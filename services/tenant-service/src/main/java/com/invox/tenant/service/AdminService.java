package com.invox.tenant.service;

import com.invox.security.InvoxPrincipal;
import com.invox.tenant.dto.AdminAuditLogResponse;
import com.invox.tenant.dto.AdminTenantSummaryResponse;
import com.invox.tenant.dto.PlatformOverviewResponse;
import com.invox.tenant.dto.TenantStatusChangeRequest;
import com.invox.tenant.entity.AuditAction;
import com.invox.tenant.entity.AuditVisibility;
import com.invox.tenant.entity.Tenant;
import com.invox.tenant.entity.TenantStatus;
import com.invox.tenant.exception.TenantApiException;
import com.invox.tenant.repository.InvitationRepository;
import com.invox.tenant.repository.MembershipRepository;
import com.invox.tenant.repository.TenantRepository;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class AdminService {

    public static final int MAX_PAGE_SIZE = 100;
    private static final Set<String> TENANT_SORT_FIELDS = Set.of(
            "createdAt", "updatedAt", "name", "slug", "status"
    );
    private static final Set<String> AUDIT_SORT_FIELDS = Set.of(
            "createdAt", "action", "visibility"
    );

    private final TenantRepository tenantRepository;
    private final MembershipRepository membershipRepository;
    private final InvitationRepository invitationRepository;
    private final AuditLogService auditLogService;

    public AdminService(
            TenantRepository tenantRepository,
            MembershipRepository membershipRepository,
            InvitationRepository invitationRepository,
            AuditLogService auditLogService
    ) {
        this.tenantRepository = tenantRepository;
        this.membershipRepository = membershipRepository;
        this.invitationRepository = invitationRepository;
        this.auditLogService = auditLogService;
    }

    @Transactional(readOnly = true)
    public PlatformOverviewResponse getOverview() {
        long active = tenantRepository.countByStatus(TenantStatus.ACTIVE);
        long suspended = tenantRepository.countByStatus(TenantStatus.SUSPENDED);
        long deleted = tenantRepository.countByStatus(TenantStatus.DELETED);
        long total = active + suspended + deleted;
        long activeMemberships = membershipRepository.countActiveMembershipsInNonDeletedTenants();
        long uniqueUsers = membershipRepository.countDistinctActiveUsersInNonDeletedTenants();
        long pendingInvites = invitationRepository.countActivePendingInvitations(Instant.now());
        return new PlatformOverviewResponse(
                total,
                active,
                suspended,
                deleted,
                activeMemberships,
                uniqueUsers,
                pendingInvites
        );
    }

    @Transactional(readOnly = true)
    public Page<AdminTenantSummaryResponse> listTenants(
            String queryText,
            TenantStatus status,
            Pageable pageable
    ) {
        Pageable bounded = clampAndValidatePageable(pageable, TENANT_SORT_FIELDS);
        Specification<Tenant> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (hasText(queryText)) {
                String pattern = "%" + queryText.trim().toLowerCase(Locale.ROOT) + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("name")), pattern),
                        cb.like(cb.lower(root.get("slug")), pattern)
                ));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };

        Page<Tenant> page = tenantRepository.findAll(spec, bounded);
        List<UUID> tenantIds = page.getContent().stream().map(Tenant::getId).toList();
        if (tenantIds.isEmpty()) {
            return page.map(t -> AdminTenantSummaryResponse.from(t, 0L, List.of()));
        }

        Map<UUID, Long> memberCounts = loadActiveMemberCounts(tenantIds);
        Map<UUID, List<String>> ownerEmailsByTenant = loadActiveOwnerEmails(tenantIds);

        return page.map(tenant -> AdminTenantSummaryResponse.from(
                tenant,
                memberCounts.getOrDefault(tenant.getId(), 0L),
                ownerEmailsByTenant.getOrDefault(tenant.getId(), List.of())
        ));
    }

    @Transactional
    public AdminTenantSummaryResponse suspendTenant(
            InvoxPrincipal principal,
            UUID tenantId,
            TenantStatusChangeRequest request
    ) {
        Tenant tenant = tenantRepository.findByIdForUpdate(tenantId)
                .orElseThrow(() -> new TenantApiException(HttpStatus.NOT_FOUND, "Workspace not found"));

        if (tenant.getStatus() == TenantStatus.DELETED) {
            throw new TenantApiException(HttpStatus.CONFLICT, "Cannot suspend a deleted workspace");
        }
        if (tenant.getStatus() == TenantStatus.SUSPENDED) {
            throw new TenantApiException(HttpStatus.CONFLICT, "Workspace is already suspended");
        }

        Map<String, Object> before = snapshotOperationalStatus(tenant);
        tenant.setStatus(TenantStatus.SUSPENDED);
        tenant = tenantRepository.saveAndFlush(tenant);

        Map<String, Object> after = new LinkedHashMap<>(snapshotOperationalStatus(tenant));
        after.put("reason", request.reason());

        auditLogService.record(
                tenant.getId(),
                principal.sub(),
                principal.email(),
                AuditAction.TENANT_SUSPENDED,
                "TENANT",
                tenant.getId().toString(),
                before,
                after,
                AuditVisibility.PLATFORM_ONLY
        );

        return toSummary(tenant);
    }

    @Transactional
    public AdminTenantSummaryResponse reactivateTenant(
            InvoxPrincipal principal,
            UUID tenantId,
            TenantStatusChangeRequest request
    ) {
        Tenant tenant = tenantRepository.findByIdForUpdate(tenantId)
                .orElseThrow(() -> new TenantApiException(HttpStatus.NOT_FOUND, "Workspace not found"));

        if (tenant.getStatus() == TenantStatus.DELETED) {
            throw new TenantApiException(HttpStatus.CONFLICT, "Deleted workspaces cannot be reactivated");
        }
        if (tenant.getStatus() == TenantStatus.ACTIVE) {
            throw new TenantApiException(HttpStatus.CONFLICT, "Workspace is already active");
        }

        Map<String, Object> before = snapshotOperationalStatus(tenant);
        tenant.setStatus(TenantStatus.ACTIVE);
        tenant = tenantRepository.saveAndFlush(tenant);

        Map<String, Object> after = new LinkedHashMap<>(snapshotOperationalStatus(tenant));
        after.put("reason", request.reason());

        auditLogService.record(
                tenant.getId(),
                principal.sub(),
                principal.email(),
                AuditAction.TENANT_REACTIVATED,
                "TENANT",
                tenant.getId().toString(),
                before,
                after,
                AuditVisibility.PLATFORM_ONLY
        );

        return toSummary(tenant);
    }

    @Transactional(readOnly = true)
    public Page<AdminAuditLogResponse> listAuditLogs(
            UUID tenantId,
            String action,
            String actor,
            AuditVisibility visibility,
            Pageable pageable
    ) {
        return auditLogService.findForPlatform(
                tenantId,
                action,
                actor,
                visibility,
                clampAndValidatePageable(pageable, AUDIT_SORT_FIELDS)
        );
    }

    private AdminTenantSummaryResponse toSummary(Tenant tenant) {
        List<UUID> single = List.of(tenant.getId());
        Map<UUID, Long> counts = loadActiveMemberCounts(single);
        Map<UUID, List<String>> owners = loadActiveOwnerEmails(single);
        return AdminTenantSummaryResponse.from(
                tenant,
                counts.getOrDefault(tenant.getId(), 0L),
                owners.getOrDefault(tenant.getId(), List.of())
        );
    }

    private Map<UUID, Long> loadActiveMemberCounts(List<UUID> tenantIds) {
        Map<UUID, Long> counts = new HashMap<>(tenantIds.size());
        for (Object[] row : membershipRepository.countActiveMembershipsByTenantIds(tenantIds)) {
            UUID id = (UUID) row[0];
            Long count = (Long) row[1];
            counts.put(id, count != null ? count : 0L);
        }
        return counts;
    }

    private Map<UUID, List<String>> loadActiveOwnerEmails(List<UUID> tenantIds) {
        Map<UUID, List<String>> map = new HashMap<>(tenantIds.size());
        for (Object[] row : membershipRepository.findActiveOwnerEmailsByTenantIds(tenantIds)) {
            UUID id = (UUID) row[0];
            String email = (String) row[1];
            if (hasText(email)) {
                map.computeIfAbsent(id, ignored -> new ArrayList<>()).add(email);
            }
        }
        return map;
    }

    private static Map<String, Object> snapshotOperationalStatus(Tenant tenant) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", tenant.getId());
        map.put("slug", tenant.getSlug());
        map.put("status", tenant.getStatus().name());
        return map;
    }

    static Pageable clampAndValidatePageable(Pageable pageable, Set<String> allowedSortProperties) {
        if (pageable == null || pageable.isUnpaged()) {
            return PageRequest.of(0, 20);
        }
        pageable.getSort().forEach(order -> {
            if (!allowedSortProperties.contains(order.getProperty())) {
                throw new TenantApiException(
                        HttpStatus.BAD_REQUEST,
                        "Unsupported sort property: " + order.getProperty()
                );
            }
        });
        int page = Math.max(0, pageable.getPageNumber());
        int size = Math.min(MAX_PAGE_SIZE, Math.max(1, pageable.getPageSize()));
        return PageRequest.of(page, size, pageable.getSort());
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
