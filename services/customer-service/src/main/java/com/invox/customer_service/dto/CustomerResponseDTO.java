package com.invox.customer_service.dto;

import com.invox.customer_service.entity.Customer;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CustomerResponseDTO {

    private UUID id;
    private UUID tenantId;
    private String name;
    private String email;
    private String phone;
    private String contactPerson;
    private String country;
    private String addressLine1;
    private String addressLine2;
    private String city;
    private String state;
    private String postalCode;
    private String taxId;
    private String notes;
    private boolean active;
    private Long version;
    private Instant createdAt;
    private Instant updatedAt;

    public static CustomerResponseDTO from(Customer customer) {
        return CustomerResponseDTO.builder()
                .id(customer.getId())
                .tenantId(customer.getTenantId())
                .name(customer.getName())
                .email(customer.getEmail())
                .phone(customer.getPhone())
                .contactPerson(customer.getContactPerson())
                .country(customer.getCountry())
                .addressLine1(customer.getAddressLine1())
                .addressLine2(customer.getAddressLine2())
                .city(customer.getCity())
                .state(customer.getState())
                .postalCode(customer.getPostalCode())
                .taxId(customer.getTaxId())
                .notes(customer.getNotes())
                .active(customer.isActive())
                .version(customer.getVersion())
                .createdAt(customer.getCreatedAt())
                .updatedAt(customer.getUpdatedAt())
                .build();
    }
}
