package com.invox.invoice.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InvoiceItemRequest {

    private UUID productId;

    @Size(max = 64, message = "SKU must be at most 64 characters")
    private String sku;

    @NotBlank(message = "Item description is required")
    @Size(max = 300, message = "Item description must be at most 300 characters")
    private String description;

    @Size(max = 32, message = "Unit must be at most 32 characters")
    private String unit;

    @NotNull(message = "Quantity is required")
    @DecimalMin(value = "0.001", message = "Quantity must be greater than 0")
    @Digits(integer = 9, fraction = 3, message = "Quantity must have at most 3 decimal places")
    private BigDecimal quantity;

    @NotNull(message = "Unit price is required")
    @DecimalMin(value = "0.00", message = "Unit price must be >= 0")
    @Digits(integer = 12, fraction = 2, message = "Unit price must have at most 2 decimal places")
    private BigDecimal unitPrice;

    @DecimalMin(value = "0.00", message = "Tax rate must be >= 0")
    @DecimalMax(value = "100.00", message = "Tax rate must be <= 100")
    @Digits(integer = 3, fraction = 2, message = "Tax rate must have at most 2 decimal places")
    private BigDecimal taxRate;
}
