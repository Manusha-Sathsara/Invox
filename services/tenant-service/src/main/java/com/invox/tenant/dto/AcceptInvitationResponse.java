package com.invox.tenant.dto;

import com.invox.security.WorkspaceRole;
import com.invox.tenant.entity.MembershipStatus;

import java.util.UUID;

public record AcceptInvitationResponse(
        UUID tenantId,
        String tenantSlug,
        String tenantName,
        UUID membershipId,
        WorkspaceRole role,
        MembershipStatus status,
        long membershipVersion
) {
}
