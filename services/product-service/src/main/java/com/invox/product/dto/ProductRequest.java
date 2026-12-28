package com.invox.product.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProductRequest {

    @Size(max = 64, message = "SKU must be at most 64 characters")
    private String sku;

    @NotBlank(message = "Product name is required")
    @Size(max = 160, message = "Product name must be at most 160 characters")
    private String name;

    @Size(max = 1000, message = "Description must be at most 1000 characters")
    private String description;

    @NotNull(message = "Unit price is required")
    @DecimalMin(value = "0.00", inclusive = true, message = "Unit price must be greater than or equal to 0.00")
    @Digits(integer = 12, fraction = 2, message = "Unit price must have at most 12 integer digits and 2 decimal places")
    private BigDecimal unitPrice;

    @Size(max = 32, message = "Unit must be at most 32 characters")
    private String unit;

    @DecimalMin(value = "0.00", inclusive = true, message = "Tax rate must be greater than or equal to 0.00")
    @DecimalMax(value = "100.00", inclusive = true, message = "Tax rate must be less than or equal to 100.00")
    @Digits(integer = 3, fraction = 2, message = "Tax rate must have at most 3 integer digits and 2 decimal places")
    private BigDecimal taxRate;

    private Boolean active;

    @PositiveOrZero(message = "Version must be zero or positive")
    private Long version;
}
