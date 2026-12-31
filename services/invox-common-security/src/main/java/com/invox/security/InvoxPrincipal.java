package com.invox.security;

import java.util.Set;
import java.util.UUID;

/**
 * Authenticated Invox principal resolved from verified gateway and workspace tokens.
 * {@code tenantId} and {@code role} may be {@code null} on identity-only onboarding routes.
 */
public record InvoxPrincipal(
        String sub,
        String email,
        UUID tenantId,
        WorkspaceRole role,
        Set<InvoxPermission> permissions,
        long membershipVersion,
        Set<String> platformRoles,
        Set<String> platformScopes,
        boolean superAdminEligible
) {
    public InvoxPrincipal(
            String sub,
            String email,
            UUID tenantId,
            WorkspaceRole role,
            Set<InvoxPermission> permissions,
            long membershipVersion
    ) {
        this(sub, email, tenantId, role, permissions, membershipVersion, Set.of(), Set.of(), false);
    }

    public InvoxPrincipal {
        if (sub == null || sub.isBlank()) {
            throw new IllegalArgumentException("Principal sub must not be blank");
        }
        permissions = permissions == null ? Set.of() : Set.copyOf(permissions);
        platformRoles = platformRoles == null ? Set.of() : Set.copyOf(platformRoles);
        platformScopes = platformScopes == null ? Set.of() : Set.copyOf(platformScopes);
    }
}
