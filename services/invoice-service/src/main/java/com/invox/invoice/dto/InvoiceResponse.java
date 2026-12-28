package com.invox.invoice.dto;

import com.invox.invoice.entity.Invoice;
import com.invox.invoice.entity.InvoiceStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InvoiceResponse {

    private UUID id;
    private UUID tenantId;
    private String invoiceNumber;
    private UUID customerId;
    private String customerName;
    private String customerEmail;
    private String customerAddress;
    private String currency;
    private InvoiceStatus status;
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
    private List<InvoiceItemResponse> items;

    public static InvoiceResponse from(Invoice invoice, LocalDate today) {
        boolean overdue = invoice.isOverdue(today);
        List<InvoiceItemResponse> itemResponses = invoice.getItems().stream()
                .map(InvoiceItemResponse::from)
                .toList();

        return InvoiceResponse.builder()
                .id(invoice.getId())
                .tenantId(invoice.getTenantId())
                .invoiceNumber(invoice.getInvoiceNumber())
                .customerId(invoice.getCustomerId())
                .customerName(invoice.getCustomerName())
                .customerEmail(invoice.getCustomerEmail())
                .customerAddress(invoice.getCustomerAddress())
                .currency(invoice.getCurrency())
                .status(overdue ? InvoiceStatus.OVERDUE : invoice.getStatus())
                .overdue(overdue)
                .issueDate(invoice.getIssueDate())
                .dueDate(invoice.getDueDate())
                .subtotal(invoice.getSubtotal())
                .discountAmount(invoice.getDiscountAmount())
                .taxTotal(invoice.getTaxTotal())
                .totalAmount(invoice.getTotalAmount())
                .amountPaid(invoice.getAmountPaid())
                .balanceDue(invoice.balanceDue())
                .notes(invoice.getNotes())
                .paymentInstructions(invoice.getPaymentInstructions())
                .version(invoice.getVersion())
                .issuedAt(invoice.getIssuedAt())
                .voidedAt(invoice.getVoidedAt())
                .createdBySub(invoice.getCreatedBySub())
                .createdAt(invoice.getCreatedAt())
                .updatedAt(invoice.getUpdatedAt())
                .items(itemResponses)
                .build();
    }
}
