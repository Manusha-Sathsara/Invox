package com.invox.notification.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

public record InvoiceIssuedEmailRequest(
        UUID invoiceId,
        @NotBlank(message = "invoiceNumber is required")
        @Size(max = 64, message = "invoiceNumber must not exceed 64 characters")
        String invoiceNumber,
        @Size(max = 200, message = "customerName must not exceed 200 characters")
        String customerName,
        @NotBlank(message = "customerEmail is required")
        @Email(message = "customerEmail must be a valid email address")
        @Size(max = 255, message = "customerEmail must not exceed 255 characters")
        String customerEmail,
        @Size(max = 10, message = "currency must not exceed 10 characters")
        String currency,
        @DecimalMin(value = "0.00", message = "totalAmount must be non-negative")
        BigDecimal totalAmount,
        LocalDate dueDate,
        @Size(max = 1000, message = "notes must not exceed 1000 characters")
        String notes,
        @Size(max = 200, message = "workspaceName must not exceed 200 characters")
        String workspaceName
) {
}
