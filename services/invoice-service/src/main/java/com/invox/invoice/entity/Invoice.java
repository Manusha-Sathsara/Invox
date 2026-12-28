package com.invox.invoice.entity;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "invoices", schema = "invoice")
@Getter
@NoArgsConstructor
public class Invoice {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    // Populated and filtered automatically by Hibernate 6 from TenantContext; no setter exposed.
    @TenantId
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Setter
    @Column(name = "invoice_number", length = 40)
    private String invoiceNumber;

    @Setter
    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Setter
    @Column(name = "customer_name", nullable = false, length = 160)
    private String customerName;

    @Setter
    @Column(name = "customer_email", length = 255)
    private String customerEmail;

    @Setter
    @Column(name = "customer_address", length = 500)
    private String customerAddress;

    @Setter
    @Column(name = "currency", nullable = false, length = 3)
    private String currency = "USD";

    @Setter
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private InvoiceStatus status = InvoiceStatus.DRAFT;

    @Setter
    @Column(name = "issue_date", nullable = false)
    private LocalDate issueDate;

    @Setter
    @Column(name = "due_date", nullable = false)
    private LocalDate dueDate;

    @Setter
    @Column(name = "subtotal", nullable = false, precision = 14, scale = 2)
    private BigDecimal subtotal = new BigDecimal("0.00");

    @Setter
    @Column(name = "discount_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal discountAmount = new BigDecimal("0.00");

    @Setter
    @Column(name = "tax_total", nullable = false, precision = 14, scale = 2)
    private BigDecimal taxTotal = new BigDecimal("0.00");

    @Setter
    @Column(name = "total_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal totalAmount = new BigDecimal("0.00");

    @Setter
    @Column(name = "amount_paid", nullable = false, precision = 14, scale = 2)
    private BigDecimal amountPaid = new BigDecimal("0.00");

    @Setter
    @Column(name = "notes", length = 1500)
    private String notes;

    @Setter
    @Column(name = "payment_instructions", length = 1000)
    private String paymentInstructions;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Setter
    @Column(name = "issued_at")
    private Instant issuedAt;

    @Setter
    @Column(name = "voided_at")
    private Instant voidedAt;

    @Setter
    @Column(name = "created_by_sub", nullable = false, length = 128, updatable = false)
    private String createdBySub;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @OneToMany(mappedBy = "invoice", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("sortOrder ASC")
    @BatchSize(size = 50)
    private List<InvoiceItem> items = new ArrayList<>();

    public void addItem(InvoiceItem item) {
        item.setInvoice(this);
        this.items.add(item);
    }

    public void replaceItems(List<InvoiceItem> newItems) {
        this.items.clear();
        for (InvoiceItem item : newItems) {
            addItem(item);
        }
    }

    public BigDecimal balanceDue() {
        BigDecimal balance = totalAmount.subtract(amountPaid);
        return balance.signum() < 0 ? new BigDecimal("0.00") : balance;
    }

    public boolean isOverdue(LocalDate today) {
        return (status == InvoiceStatus.SENT || status == InvoiceStatus.PARTIAL || status == InvoiceStatus.OVERDUE)
                && dueDate.isBefore(today)
                && balanceDue().signum() > 0;
    }

    public InvoiceStatus effectiveStatus(LocalDate today) {
        return isOverdue(today) ? InvoiceStatus.OVERDUE : status;
    }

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
