package com.invox.tenant.dto;

public record PlatformOverviewResponse(
        long totalTenants,
        long activeTenants,
        long suspendedTenants,
        long deletedTenants,
        long totalActiveMemberships,
        long uniqueUsers,
        long pendingInvitations
) {
}
