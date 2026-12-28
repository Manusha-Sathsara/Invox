package com.invox.invoice.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InvoiceRequest {

    @NotNull(message = "Customer ID is required")
    private UUID customerId;

    private String customerName;
    private String customerEmail;
    private String customerBillingAddress;

    @NotNull(message = "Issue date is required")
    private LocalDate issueDate;

    @NotNull(message = "Due date is required")
    private LocalDate dueDate;

    private String currency;
    private BigDecimal discountTotal;
    private String notes;

    @NotEmpty(message = "At least one invoice line item is required")
    @Valid
    private List<InvoiceItemRequest> items;
}
