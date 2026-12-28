package com.invox.customer_service.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "customers", schema = "customer")
@Getter
@NoArgsConstructor
public class Customer {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    // Populated and filtered automatically by Hibernate 6 from TenantContext; no setter exposed.
    @TenantId
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Setter
    @Column(name = "name", nullable = false, length = 160)
    private String name;

    @Setter
    @Column(name = "email", nullable = false, length = 255)
    private String email;

    @Setter
    @Column(name = "phone", length = 48)
    private String phone;

    @Setter
    @Column(name = "contact_person", length = 120)
    private String contactPerson;

    @Setter
    @Column(name = "country", length = 80)
    private String country;

    @Setter
    @Column(name = "address_line1", length = 200)
    private String addressLine1;

    @Setter
    @Column(name = "address_line2", length = 200)
    private String addressLine2;

    @Setter
    @Column(name = "city", length = 100)
    private String city;

    @Setter
    @Column(name = "state", length = 100)
    private String state;

    @Setter
    @Column(name = "postal_code", length = 32)
    private String postalCode;

    @Setter
    @Column(name = "tax_id", length = 64)
    private String taxId;

    @Setter
    @Column(name = "notes", length = 1000)
    private String notes;

    @Setter
    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (this.createdAt == null) {
            this.createdAt = now;
        }
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }
}
