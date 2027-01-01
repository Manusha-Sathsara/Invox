package com.invox.tenant.dto;

import com.invox.tenant.entity.Tenant;
import com.invox.tenant.entity.TenantStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record AdminTenantSummaryResponse(
        UUID id,
        String name,
        String slug,
        TenantStatus status,
        String currency,
        boolean hasIssuedInvoice,
        long activeMemberCount,
        List<String> ownerEmails,
        Instant createdAt,
        Instant updatedAt
) {
    public static AdminTenantSummaryResponse from(
            Tenant tenant,
            long activeMemberCount,
            List<String> ownerEmails
    ) {
        return new AdminTenantSummaryResponse(
                tenant.getId(),
                tenant.getName(),
                tenant.getSlug(),
                tenant.getStatus(),
                tenant.getCurrency(),
                tenant.isHasIssuedInvoice(),
                activeMemberCount,
                ownerEmails == null ? List.of() : List.copyOf(ownerEmails),
                tenant.getCreatedAt(),
                tenant.getUpdatedAt()
        );
    }
}
