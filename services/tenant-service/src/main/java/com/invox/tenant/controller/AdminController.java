package com.invox.tenant.controller;

import com.invox.security.InvoxPrincipal;
import com.invox.tenant.dto.AdminAuditLogResponse;
import com.invox.tenant.dto.AdminTenantSummaryResponse;
import com.invox.tenant.dto.PlatformOverviewResponse;
import com.invox.tenant.dto.TenantStatusChangeRequest;
import com.invox.tenant.entity.AuditVisibility;
import com.invox.tenant.entity.TenantStatus;
import com.invox.tenant.service.AdminService;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin")
public class AdminController {

    private final AdminService adminService;

    public AdminController(AdminService adminService) {
        this.adminService = adminService;
    }

    @GetMapping("/overview")
    @PreAuthorize("hasAuthority('platform:read')")
    public PlatformOverviewResponse getOverview() {
        return adminService.getOverview();
    }

    @GetMapping("/tenants")
    @PreAuthorize("hasAuthority('platform:read')")
    public Page<AdminTenantSummaryResponse> listTenants(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) TenantStatus status,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        return adminService.listTenants(q, status, pageable);
    }

    @PostMapping("/tenants/{tenantId}/suspend")
    @PreAuthorize("hasAuthority('platform:manage')")
    public AdminTenantSummaryResponse suspendTenant(
            @AuthenticationPrincipal InvoxPrincipal principal,
            @PathVariable UUID tenantId,
            @Valid @RequestBody TenantStatusChangeRequest request
    ) {
        return adminService.suspendTenant(principal, tenantId, request);
    }

    @PostMapping("/tenants/{tenantId}/reactivate")
    @PreAuthorize("hasAuthority('platform:manage')")
    public AdminTenantSummaryResponse reactivateTenant(
            @AuthenticationPrincipal InvoxPrincipal principal,
            @PathVariable UUID tenantId,
            @Valid @RequestBody TenantStatusChangeRequest request
    ) {
        return adminService.reactivateTenant(principal, tenantId, request);
    }

    @GetMapping("/audit-logs")
    @PreAuthorize("hasAuthority('platform:read')")
    public Page<AdminAuditLogResponse> listAuditLogs(
            @RequestParam(required = false) UUID tenantId,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String actor,
            @RequestParam(required = false) AuditVisibility visibility,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        return adminService.listAuditLogs(tenantId, action, actor, visibility, pageable);
    }
}
