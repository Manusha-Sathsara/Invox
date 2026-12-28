package com.invox.invoice.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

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

    @NotBlank(message = "Customer name is required")
    @Size(max = 160, message = "Customer name must be at most 160 characters")
    private String customerName;

    @Email(message = "Customer email must be a valid email address")
    @Size(max = 255, message = "Customer email must be at most 255 characters")
    private String customerEmail;

    @Size(max = 500, message = "Customer address must be at most 500 characters")
    private String customerAddress;

    @Pattern(regexp = "^[A-Za-z]{3}$", message = "Currency must be a 3-letter ISO-4217 code")
    private String currency;

    @NotNull(message = "Issue date is required")
    private LocalDate issueDate;

    @NotNull(message = "Due date is required")
    private LocalDate dueDate;

    @DecimalMin(value = "0.00", message = "Discount amount must be >= 0")
    @Digits(integer = 12, fraction = 2, message = "Discount amount must have at most 2 decimal places")
    private BigDecimal discountAmount;

    @Size(max = 1500, message = "Notes must be at most 1500 characters")
    private String notes;

    @Size(max = 1000, message = "Payment instructions must be at most 1000 characters")
    private String paymentInstructions;

    /**
     * Optional optimistic-lock guard checked on PUT /api/v1/invoices/{id}.
     */
    private Long expectedVersion;

    @NotEmpty(message = "At least one invoice line item is required")
    @Valid
    private List<InvoiceItemRequest> items;
}
