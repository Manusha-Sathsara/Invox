package com.invox.payment.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "payments", schema = "payment")
@Getter
@NoArgsConstructor
public class Payment {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    // Populated and filtered automatically by Hibernate 6 from TenantContext; no setter exposed.
    @TenantId
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Setter
    @Column(name = "invoice_id", nullable = false, updatable = false)
    private UUID invoiceId;

    @Setter
    @Column(name = "idempotency_key", nullable = false, length = 128, updatable = false)
    private String idempotencyKey;

    @Setter
    @Column(name = "request_hash", nullable = false, length = 64, updatable = false)
    private String requestHash;

    @Setter
    @Column(name = "amount", nullable = false, precision = 14, scale = 2, updatable = false)
    private BigDecimal amount;

    @Setter
    @Enumerated(EnumType.STRING)
    @Column(name = "method", nullable = false, length = 32, updatable = false)
    private PaymentMethod method;

    @Setter
    @Column(name = "reference", length = 128, updatable = false)
    private String reference;

    @Setter
    @Column(name = "payment_date", nullable = false, updatable = false)
    private LocalDate paymentDate;

    @Setter
    @Column(name = "notes", length = 1000, updatable = false)
    private String notes;

    @Setter
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private PaymentStatus status;

    @Setter
    @Column(name = "sync_attempts", nullable = false)
    private int syncAttempts;

    @Setter
    @Column(name = "last_sync_error", length = 500)
    private String lastSyncError;

    @Setter
    @Column(name = "created_by_sub", nullable = false, length = 128, updatable = false)
    private String createdBySub;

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
