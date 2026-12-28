package com.invox.tenant.dto;

import com.invox.tenant.entity.Tenant;
import com.invox.tenant.entity.TenantStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record WorkspaceResponse(
        UUID id,
        String name,
        String slug,
        TenantStatus status,
        String currency,
        boolean hasIssuedInvoice,
        BigDecimal defaultTaxRate,
        String invoicePrefix,
        int paymentTermsDays,
        String taxId,
        String address,
        String logoUrl,
        String bankInstructions,
        long version,
        Instant createdAt,
        Instant updatedAt
) {
    public static WorkspaceResponse from(Tenant tenant) {
        return new WorkspaceResponse(
                tenant.getId(),
                tenant.getName(),
                tenant.getSlug(),
                tenant.getStatus(),
                tenant.getCurrency(),
                tenant.isHasIssuedInvoice(),
                tenant.getDefaultTaxRate(),
                tenant.getInvoicePrefix(),
                tenant.getPaymentTermsDays(),
                tenant.getTaxId(),
                tenant.getAddress(),
                tenant.getLogoUrl(),
                tenant.getBankInstructions(),
                tenant.getVersion(),
                tenant.getCreatedAt(),
                tenant.getUpdatedAt()
        );
    }
}
