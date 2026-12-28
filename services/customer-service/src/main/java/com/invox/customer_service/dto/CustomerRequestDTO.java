package com.invox.customer_service.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CustomerRequestDTO {

    @NotBlank(message = "Customer name is required")
    @Size(max = 160, message = "Customer name must be at most 160 characters")
    private String name;

    @NotBlank(message = "Customer email is required")
    @Email(message = "Invalid email format")
    @Size(max = 255, message = "Customer email must be at most 255 characters")
    private String email;

    @Size(max = 48, message = "Phone must be at most 48 characters")
    private String phone;

    @Size(max = 120, message = "Contact person must be at most 120 characters")
    private String contactPerson;

    @Size(max = 80, message = "Country must be at most 80 characters")
    private String country;

    @Size(max = 200, message = "Address line 1 must be at most 200 characters")
    private String addressLine1;

    @Size(max = 200, message = "Address line 2 must be at most 200 characters")
    private String addressLine2;

    @Size(max = 100, message = "City must be at most 100 characters")
    private String city;

    @Size(max = 100, message = "State must be at most 100 characters")
    private String state;

    @Size(max = 32, message = "Postal code must be at most 32 characters")
    private String postalCode;

    @Size(max = 64, message = "Tax ID must be at most 64 characters")
    private String taxId;

    @Size(max = 1000, message = "Notes must be at most 1000 characters")
    private String notes;

    private Boolean active;

    @PositiveOrZero(message = "Version must be zero or positive")
    private Long version;
}
