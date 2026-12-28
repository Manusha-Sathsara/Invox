package com.invox.notification.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Snapshot representation of {@code invoice-service}'s {@code InvoiceResponse} JSON contract.
 * Persisted into {@code notification.pdf_jobs.invoice_snapshot_json} at enqueue time so background
 * PDF workers never rely on short-lived user tokens.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class InvoiceSnapshot {

    private UUID id;
    private UUID tenantId;
    private String workspaceName;
    private String invoiceNumber;
    private UUID customerId;
    private String customerName;
    private String customerEmail;
    private String customerAddress;
    private String currency;
    private String status;
    private boolean overdue;
    private LocalDate issueDate;
    private LocalDate dueDate;
    private BigDecimal subtotal;
    private BigDecimal discountAmount;
    private BigDecimal taxTotal;
    private BigDecimal totalAmount;
    private BigDecimal amountPaid;
    private BigDecimal balanceDue;
    private String notes;
    private String paymentInstructions;
    private Long version;
    private Instant issuedAt;
    private Instant voidedAt;
    private String createdBySub;
    private Instant createdAt;
    private Instant updatedAt;
    private List<InvoiceItemSnapshot> items;
}
