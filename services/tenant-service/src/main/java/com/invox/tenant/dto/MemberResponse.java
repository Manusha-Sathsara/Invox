package com.invox.tenant.dto;

import com.invox.security.WorkspaceRole;
import com.invox.tenant.entity.Membership;
import com.invox.tenant.entity.MembershipStatus;

import java.time.Instant;
import java.util.UUID;

public record MemberResponse(
        UUID id,
        UUID tenantId,
        String userSub,
        String email,
        String displayName,
        WorkspaceRole role,
        MembershipStatus status,
        long membershipVersion,
        Instant createdAt,
        Instant updatedAt
) {
    public static MemberResponse from(Membership membership) {
        return new MemberResponse(
                membership.getId(),
                membership.getTenantId(),
                membership.getUserSub(),
                membership.getEmail(),
                membership.getDisplayName(),
                membership.getRole(),
                membership.getStatus(),
                membership.getMembershipVer(),
                membership.getCreatedAt(),
                membership.getUpdatedAt()
        );
    }
}
