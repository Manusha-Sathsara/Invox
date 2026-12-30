package com.invox.tenant.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public record CreateWorkspaceRequest(
        @NotBlank(message = "Workspace name is required")
        @Size(max = 160, message = "Workspace name must be at most 160 characters")
        String name,

        @NotBlank(message = "Workspace slug is required")
        @Pattern(regexp = "^[a-zA-Z0-9-]{3,64}$", message = "Slug must be 3-64 characters containing letters, digits, or hyphens")
        String slug,

        @Pattern(regexp = "^[a-zA-Z]{3}$", message = "Currency must be a 3-letter ISO-4217 code")
        String currency,

        @DecimalMin(value = "0.00", message = "Default tax rate must be non-negative")
        @DecimalMax(value = "100.00", message = "Default tax rate must be at most 100.00")
        BigDecimal defaultTaxRate,

        @Size(min = 1, max = 16, message = "Invoice prefix must be 1-16 characters")
        String invoicePrefix,

        @Min(value = 0, message = "Payment terms days must be non-negative")
        @Max(value = 365, message = "Payment terms days must be at most 365")
        Integer paymentTermsDays,

        @Size(max = 64)
        String taxId,

        @Size(max = 500)
        String address,

        @Size(max = 500)
        @Pattern(regexp = "^$|^https://\\S+$", message = "Logo URL must be a valid https:// URL")
        String logoUrl,

        @Size(max = 1000)
        String bankInstructions
) {
}
