package com.invox.tenant.dto;

public record IdentityProfileResponse(
        String sub,
        String email,
        boolean superAdminEligible,
        boolean superAdminActive
) {
}
