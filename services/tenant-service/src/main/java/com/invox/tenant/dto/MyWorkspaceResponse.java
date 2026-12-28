package com.invox.tenant.dto;

import com.invox.security.WorkspaceRole;
import com.invox.tenant.entity.MembershipStatus;
import com.invox.tenant.entity.TenantStatus;

import java.util.UUID;

public record MyWorkspaceResponse(
        UUID tenantId,
        String slug,
        String name,
        TenantStatus status,
        String currency,
        boolean hasIssuedInvoice,
        WorkspaceRole role,
        MembershipStatus membershipStatus,
        long membershipVersion
) {
}
