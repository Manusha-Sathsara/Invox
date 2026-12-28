package com.invox.tenant.dto;

import com.invox.security.WorkspaceRole;
import com.invox.tenant.entity.Invitation;
import com.invox.tenant.entity.InvitationStatus;

import java.time.Instant;
import java.util.UUID;

public record InvitationResponse(
        UUID id,
        UUID tenantId,
        String tenantSlug,
        String tenantName,
        String email,
        WorkspaceRole role,
        String invitedBySub,
        InvitationStatus status,
        Instant expiresAt,
        Instant createdAt,
        Instant updatedAt
) {
    public static InvitationResponse from(Invitation invitation, String tenantSlug, String tenantName) {
        return new InvitationResponse(
                invitation.getId(),
                invitation.getTenantId(),
                tenantSlug,
                tenantName,
                invitation.getEmail(),
                invitation.getRole(),
                invitation.getInvitedBySub(),
                invitation.getStatus(),
                invitation.getExpiresAt(),
                invitation.getCreatedAt(),
                invitation.getUpdatedAt()
        );
    }
}
