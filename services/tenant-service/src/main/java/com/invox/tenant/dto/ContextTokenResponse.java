package com.invox.tenant.dto;

import com.invox.security.WorkspaceRole;

import java.util.UUID;

public record ContextTokenResponse(
        String token,
        long expiresIn,
        UUID tenantId,
        String slug,
        String name,
        String currency,
        WorkspaceRole role,
        long membershipVersion
) {
}
