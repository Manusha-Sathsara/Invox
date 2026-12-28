package com.invox.invoice.service;

import com.invox.invoice.dto.*;
import com.invox.invoice.entity.Invoice;
import com.invox.invoice.entity.InvoiceItem;
import com.invox.invoice.entity.InvoiceStatus;
import com.invox.invoice.event.InvoiceIssuedEvent;
import com.invox.invoice.multitenancy.TenantContext;
import com.invox.invoice.repository.InvoiceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class InvoiceService {

    private final InvoiceRepository invoiceRepository;
    private final ApplicationEventPublisher eventPublisher;

    @Transactional(readOnly = true)
    public List<InvoiceResponse> getAllInvoices() {
        String tenantId = getEffectiveTenantId();
        log.debug("Fetching all invoices for tenant: {}", tenantId);
        return invoiceRepository.findByTenantIdOrderByCreatedAtDesc(tenantId)
                .stream()
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public InvoiceResponse getInvoiceById(UUID id) {
        String tenantId = getEffectiveTenantId();
        Invoice invoice = invoiceRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new RuntimeException("Invoice not found with ID: " + id));
        return mapToResponse(invoice);
    }

    @Transactional
    public InvoiceResponse createInvoice(InvoiceRequest request) {
        String tenantId = getEffectiveTenantId();
        String invoiceNumber = generateInvoiceNumber(tenantId);
        log.info("Creating invoice '{}' for tenant '{}'", invoiceNumber, tenantId);

        Invoice invoice = Invoice.builder()
                .tenantId(tenantId)
                .invoiceNumber(invoiceNumber)
                .customerId(request.getCustomerId())
                .customerName(request.getCustomerName())
                .customerEmail(request.getCustomerEmail())
                .customerBillingAddress(request.getCustomerBillingAddress())
                .status(InvoiceStatus.DRAFT)
                .issueDate(request.getIssueDate())
                .dueDate(request.getDueDate())
                .currency(request.getCurrency() != null ? request.getCurrency() : "USD")
                .discountTotal(request.getDiscountTotal() != null ? request.getDiscountTotal() : BigDecimal.ZERO)
                .notes(request.getNotes())
                .paidAmount(BigDecimal.ZERO)
                .build();

        // Calculate line items and totals
        BigDecimal subtotal = BigDecimal.ZERO;
        BigDecimal taxTotal = BigDecimal.ZERO;

        for (InvoiceItemRequest itemReq : request.getItems()) {
            BigDecimal qty = itemReq.getQuantity();
            BigDecimal price = itemReq.getUnitPrice();
            BigDecimal taxRate = itemReq.getTaxRate() != null ? itemReq.getTaxRate() : BigDecimal.ZERO;

            BigDecimal itemNet = qty.multiply(price).setScale(2, RoundingMode.HALF_UP);
            BigDecimal itemTax = itemNet.multiply(taxRate.divide(BigDecimal.valueOf(100), 4, RoundingMode.HALF_UP))
                    .setScale(2, RoundingMode.HALF_UP);
            BigDecimal lineTotal = itemNet.add(itemTax);

            subtotal = subtotal.add(itemNet);
            taxTotal = taxTotal.add(itemTax);

            InvoiceItem item = InvoiceItem.builder()
                    .productId(itemReq.getProductId())
                    .description(itemReq.getDescription().trim())
                    .quantity(qty)
                    .unitPrice(price)
                    .taxRate(taxRate)
                    .taxAmount(itemTax)
                    .lineTotal(lineTotal)
                    .build();

            invoice.addItem(item);
        }

        BigDecimal total = subtotal.add(taxTotal).subtract(invoice.getDiscountTotal()).max(BigDecimal.ZERO);
        invoice.setSubtotal(subtotal);
        invoice.setTaxTotal(taxTotal);
        invoice.setTotalAmount(total);
        invoice.setBalanceAmount(total);

        Invoice saved = invoiceRepository.save(invoice);
        return mapToResponse(saved);
    }

    @Transactional
    public InvoiceResponse issueInvoice(UUID id) {
        String tenantId = getEffectiveTenantId();
        Invoice invoice = invoiceRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new RuntimeException("Invoice not found with ID: " + id));

        if (invoice.getStatus() == InvoiceStatus.CANCELLED) {
            throw new IllegalStateException("Cannot issue a cancelled invoice");
        }

        invoice.setStatus(InvoiceStatus.ISSUED);
        Invoice saved = invoiceRepository.save(invoice);

        // Publish event for PDF generation and notification
        InvoiceIssuedEvent event = InvoiceIssuedEvent.builder()
                .invoiceId(saved.getId())
                .tenantId(saved.getTenantId())
                .invoiceNumber(saved.getInvoiceNumber())
                .customerName(saved.getCustomerName())
                .customerEmail(saved.getCustomerEmail())
                .totalAmount(saved.getTotalAmount())
                .currency(saved.getCurrency())
                .dueDate(saved.getDueDate())
                .build();
        eventPublisher.publishEvent(event);
        log.info("Emitted InvoiceIssuedEvent for invoice: {}", saved.getInvoiceNumber());

        return mapToResponse(saved);
    }

    @Transactional
    public InvoiceResponse recordPayment(UUID id, RecordPaymentRequest request) {
        String tenantId = getEffectiveTenantId();
        Invoice invoice = invoiceRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new RuntimeException("Invoice not found with ID: " + id));

        BigDecimal newPaid = invoice.getPaidAmount().add(request.getAmount());
        BigDecimal newBalance = invoice.getTotalAmount().subtract(newPaid).max(BigDecimal.ZERO);

        invoice.setPaidAmount(newPaid);
        invoice.setBalanceAmount(newBalance);

        if (newBalance.compareTo(BigDecimal.ZERO) == 0) {
            invoice.setStatus(InvoiceStatus.PAID);
        } else if (newPaid.compareTo(BigDecimal.ZERO) > 0) {
            invoice.setStatus(InvoiceStatus.PARTIALLY_PAID);
        }

        Invoice saved = invoiceRepository.save(invoice);
        log.info("Recorded payment of {} for invoice {}, new balance: {}", request.getAmount(), invoice.getInvoiceNumber(), newBalance);
        return mapToResponse(saved);
    }

    private String generateInvoiceNumber(String tenantId) {
        long count = invoiceRepository.countByTenantId(tenantId) + 1;
        int year = LocalDate.now().getYear();
        return String.format("INV-%d-%04d", year, count);
    }

    private String getEffectiveTenantId() {
        String tenantId = TenantContext.getTenantId();
        return (tenantId != null && !tenantId.isBlank()) ? tenantId : "default-tenant";
    }

    private InvoiceResponse mapToResponse(Invoice invoice) {
        List<InvoiceItemResponse> items = invoice.getItems().stream()
                .map(item -> InvoiceItemResponse.builder()
                        .id(item.getId())
                        .productId(item.getProductId())
                        .description(item.getDescription())
                        .quantity(item.getQuantity())
                        .unitPrice(item.getUnitPrice())
                        .taxRate(item.getTaxRate())
                        .taxAmount(item.getTaxAmount())
                        .lineTotal(item.getLineTotal())
                        .build())
                .collect(Collectors.toList());

        return InvoiceResponse.builder()
                .id(invoice.getId())
                .tenantId(invoice.getTenantId())
                .invoiceNumber(invoice.getInvoiceNumber())
                .customerId(invoice.getCustomerId())
                .customerName(invoice.getCustomerName())
                .customerEmail(invoice.getCustomerEmail())
                .customerBillingAddress(invoice.getCustomerBillingAddress())
                .status(invoice.getStatus())
                .issueDate(invoice.getIssueDate())
                .dueDate(invoice.getDueDate())
                .currency(invoice.getCurrency())
                .subtotal(invoice.getSubtotal())
                .taxTotal(invoice.getTaxTotal())
                .discountTotal(invoice.getDiscountTotal())
                .totalAmount(invoice.getTotalAmount())
                .paidAmount(invoice.getPaidAmount())
                .balanceAmount(invoice.getBalanceAmount())
                .notes(invoice.getNotes())
                .items(items)
                .createdAt(invoice.getCreatedAt())
                .updatedAt(invoice.getUpdatedAt())
                .build();
    }
}
