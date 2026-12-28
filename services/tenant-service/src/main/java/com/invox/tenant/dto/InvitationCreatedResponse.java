package com.invox.tenant.dto;

import com.invox.security.WorkspaceRole;
import com.invox.tenant.entity.Invitation;
import com.invox.tenant.entity.InvitationStatus;

import java.time.Instant;
import java.util.UUID;

public record InvitationCreatedResponse(
        UUID id,
        String email,
        WorkspaceRole role,
        InvitationStatus status,
        Instant expiresAt,
        String inviteUrl,
        Instant createdAt
) {
    public static InvitationCreatedResponse from(Invitation invitation, String inviteUrl) {
        return new InvitationCreatedResponse(
                invitation.getId(),
                invitation.getEmail(),
                invitation.getRole(),
                invitation.getStatus(),
                invitation.getExpiresAt(),
                inviteUrl,
                invitation.getCreatedAt()
        );
    }
}
