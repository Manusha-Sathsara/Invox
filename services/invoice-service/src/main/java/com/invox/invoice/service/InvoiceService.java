package com.invox.invoice.service;

import com.invox.invoice.dto.InvoiceItemRequest;
import com.invox.invoice.dto.InvoiceRequest;
import com.invox.invoice.dto.InvoiceResponse;
import com.invox.invoice.dto.RecordPaymentRequest;
import com.invox.invoice.entity.Invoice;
import com.invox.invoice.entity.InvoiceItem;
import com.invox.invoice.entity.InvoiceStatus;
import com.invox.invoice.exception.ConflictException;
import com.invox.invoice.exception.ResourceNotFoundException;
import com.invox.invoice.repository.InvoiceRepository;
import com.invox.security.TenantContext;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class InvoiceService {

    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final BigDecimal ONE_HUNDRED = new BigDecimal("100");
    private static final String DEFAULT_CURRENCY = "USD";

    private final InvoiceRepository invoiceRepository;
    private final InvoiceSequenceService sequenceService;
    private final PaymentIdempotencyService idempotencyService;

    @Transactional(readOnly = true)
    public Page<InvoiceResponse> getInvoices(
            InvoiceStatus status,
            UUID customerId,
            String q,
            LocalDate from,
            LocalDate to,
            Pageable pageable
    ) {
        if (from != null && to != null && to.isBefore(from)) {
            throw new IllegalArgumentException("'to' date must not be before 'from' date");
        }
        LocalDate today = LocalDate.now();
        Specification<Invoice> spec = buildSearchSpecification(status, customerId, q, from, to, today);
        return invoiceRepository.findAll(spec, pageable)
                .map(invoice -> InvoiceResponse.from(invoice, today));
    }

    @Transactional(readOnly = true)
    public InvoiceResponse getInvoiceById(UUID id) {
        Invoice invoice = findOrThrow(id);
        return InvoiceResponse.from(invoice, LocalDate.now());
    }

    @Transactional
    public InvoiceResponse createInvoice(InvoiceRequest request) {
        validateDates(request.getIssueDate(), request.getDueDate());
        enforceSingleCurrency(normalizeCurrency(request.getCurrency()), null);
        String sub = requireUserSub();

        Invoice invoice = new Invoice();
        invoice.setInvoiceNumber(null);
        invoice.setStatus(InvoiceStatus.DRAFT);
        invoice.setAmountPaid(ZERO);
        invoice.setCreatedBySub(sub);
        applyDraftFields(invoice, request);

        Invoice saved = invoiceRepository.saveAndFlush(invoice);
        log.info("Created draft invoice id={} for tenant={}", saved.getId(), saved.getTenantId());
        return InvoiceResponse.from(saved, LocalDate.now());
    }

    @Transactional
    public InvoiceResponse updateInvoice(UUID id, InvoiceRequest request) {
        Invoice invoice = findOrThrowForUpdate(id);
        if (invoice.getStatus() != InvoiceStatus.DRAFT) {
            throw new ConflictException("Only DRAFT invoices can be edited");
        }
        if (request.getExpectedVersion() != null && !request.getExpectedVersion().equals(invoice.getVersion())) {
            throw new ObjectOptimisticLockingFailureException(Invoice.class, id);
        }
        validateDates(request.getIssueDate(), request.getDueDate());
        enforceSingleCurrency(normalizeCurrency(request.getCurrency()), id);

        applyDraftFields(invoice, request);
        Invoice saved = invoiceRepository.saveAndFlush(invoice);
        log.info("Updated draft invoice id={} for tenant={} version={}",
                saved.getId(), saved.getTenantId(), saved.getVersion());
        return InvoiceResponse.from(saved, LocalDate.now());
    }

    @Transactional
    public void deleteInvoice(UUID id) {
        Invoice invoice = findOrThrowForUpdate(id);
        if (invoice.getStatus() != InvoiceStatus.DRAFT) {
            throw new ConflictException("Only DRAFT invoices can be deleted");
        }
        invoiceRepository.delete(invoice);
        invoiceRepository.flush();
        log.info("Deleted draft invoice id={} for tenant={}", id, invoice.getTenantId());
    }

    @Transactional
    public InvoiceResponse issueInvoice(UUID id) {
        Invoice invoice = findOrThrowForUpdate(id);
        if (invoice.getStatus() != InvoiceStatus.DRAFT) {
            throw new ConflictException("Only DRAFT invoices can be issued");
        }
        if (invoice.getItems().isEmpty()) {
            throw new IllegalArgumentException("At least one line item is required to issue an invoice");
        }
        validateDates(invoice.getIssueDate(), invoice.getDueDate());
        if (invoice.getTotalAmount().signum() < 0) {
            throw new IllegalArgumentException("Invoice total amount must be non-negative");
        }

        String invoiceNumber = sequenceService.nextInvoiceNumber(invoice.getIssueDate().getYear());
        invoice.setInvoiceNumber(invoiceNumber);
        invoice.setStatus(InvoiceStatus.SENT);
        invoice.setIssuedAt(Instant.now());

        Invoice saved = invoiceRepository.saveAndFlush(invoice);
        log.info("Issued invoice id={} number={} for tenant={}",
                saved.getId(), saved.getInvoiceNumber(), saved.getTenantId());
        return InvoiceResponse.from(saved, LocalDate.now());
    }

    @Transactional
    public InvoiceResponse voidInvoice(UUID id) {
        Invoice invoice = findOrThrowForUpdate(id);
        boolean voidableStatus = invoice.getStatus() == InvoiceStatus.SENT
                || invoice.getStatus() == InvoiceStatus.OVERDUE;
        if (!voidableStatus) {
            throw new ConflictException("Only SENT or OVERDUE invoices can be voided");
        }
        if (invoice.getAmountPaid().signum() > 0) {
            throw new ConflictException("Cannot void an invoice that has recorded payments");
        }
        invoice.setStatus(InvoiceStatus.VOID);
        invoice.setVoidedAt(Instant.now());

        Invoice saved = invoiceRepository.saveAndFlush(invoice);
        log.info("Voided invoice id={} number={} for tenant={}",
                saved.getId(), saved.getInvoiceNumber(), saved.getTenantId());
        return InvoiceResponse.from(saved, LocalDate.now());
    }

    @Transactional
    public InvoiceResponse duplicateInvoice(UUID id) {
        Invoice source = findOrThrow(id);
        LocalDate today = LocalDate.now();

        Invoice clone = new Invoice();
        clone.setInvoiceNumber(null);
        clone.setCustomerId(source.getCustomerId());
        clone.setCustomerName(source.getCustomerName());
        clone.setCustomerEmail(source.getCustomerEmail());
        clone.setCustomerAddress(source.getCustomerAddress());
        clone.setCurrency(source.getCurrency());
        clone.setStatus(InvoiceStatus.DRAFT);
        clone.setIssueDate(today);
        clone.setDueDate(today.plusDays(30));
        clone.setAmountPaid(ZERO);
        clone.setNotes(source.getNotes());
        clone.setPaymentInstructions(source.getPaymentInstructions());
        clone.setCreatedBySub(requireUserSub());

        List<InvoiceItemRequest> clonedItemRequests = source.getItems().stream()
                .map(item -> InvoiceItemRequest.builder()
                        .productId(item.getProductId())
                        .sku(item.getSku())
                        .description(item.getDescription())
                        .unit(item.getUnit())
                        .quantity(item.getQuantity())
                        .unitPrice(item.getUnitPrice())
                        .taxRate(item.getTaxRate())
                        .build())
                .toList();
        recomputeTotalsAndItems(clone, clonedItemRequests, source.getDiscountAmount());

        Invoice saved = invoiceRepository.saveAndFlush(clone);
        log.info("Duplicated invoice sourceId={} into draft id={} for tenant={}",
                id, saved.getId(), saved.getTenantId());
        return InvoiceResponse.from(saved, today);
    }

    @Transactional
    public InvoiceResponse recordPayment(UUID id, RecordPaymentRequest request, String rawIdempotencyKey) {
        String idempotencyKey = idempotencyService.normalizeKey(rawIdempotencyKey);
        String requestHash = idempotencyKey != null ? idempotencyService.hashRequest(id, request) : null;

        if (idempotencyKey != null) {
            Optional<InvoiceResponse> replay = idempotencyService.findExisting(idempotencyKey, requestHash);
            if (replay.isPresent()) {
                return replay.get();
            }
        }

        // Acquire row lock before mutating balance so concurrent payments and duplicate keys serialize safely.
        Invoice invoice = findOrThrowForUpdate(id);

        if (idempotencyKey != null) {
            Optional<InvoiceResponse> replay = idempotencyService.findExisting(idempotencyKey, requestHash);
            if (replay.isPresent()) {
                return replay.get();
            }
        }

        if (invoice.getStatus() == InvoiceStatus.DRAFT
                || invoice.getStatus() == InvoiceStatus.VOID
                || invoice.getStatus() == InvoiceStatus.PAID) {
            throw new ConflictException("Payments cannot be recorded on a " + invoice.getStatus() + " invoice");
        }

        if (request.getAmount() == null) {
            throw new IllegalArgumentException("Payment amount is required");
        }
        BigDecimal paymentAmount = request.getAmount().setScale(2, RoundingMode.UNNECESSARY);
        if (paymentAmount.signum() <= 0) {
            throw new IllegalArgumentException("Payment amount must be greater than 0");
        }

        BigDecimal balanceDue = invoice.balanceDue();
        if (paymentAmount.compareTo(balanceDue) > 0) {
            throw new IllegalArgumentException("Overpayment not allowed");
        }

        BigDecimal newPaid = invoice.getAmountPaid().add(paymentAmount).setScale(2, RoundingMode.HALF_UP);
        invoice.setAmountPaid(newPaid);
        if (newPaid.compareTo(invoice.getTotalAmount()) == 0) {
            invoice.setStatus(InvoiceStatus.PAID);
        } else {
            invoice.setStatus(InvoiceStatus.PARTIAL);
        }

        Invoice saved = invoiceRepository.saveAndFlush(invoice);
        InvoiceResponse response = InvoiceResponse.from(saved, LocalDate.now());

        if (idempotencyKey != null) {
            idempotencyService.store(idempotencyKey, requestHash, response, 200);
        }

        log.info("Recorded payment amount={} on invoice id={} number={} status={} tenant={}",
                paymentAmount, saved.getId(), saved.getInvoiceNumber(), saved.getStatus(), saved.getTenantId());
        return response;
    }

    private void applyDraftFields(Invoice invoice, InvoiceRequest request) {
        invoice.setCustomerId(request.getCustomerId());
        invoice.setCustomerName(request.getCustomerName().trim());
        invoice.setCustomerEmail(trimToNull(request.getCustomerEmail()));
        invoice.setCustomerAddress(trimToNull(request.getCustomerAddress()));
        invoice.setCurrency(normalizeCurrency(request.getCurrency()));
        invoice.setIssueDate(request.getIssueDate());
        invoice.setDueDate(request.getDueDate());
        invoice.setNotes(trimToNull(request.getNotes()));
        invoice.setPaymentInstructions(trimToNull(request.getPaymentInstructions()));

        BigDecimal discount = request.getDiscountAmount() != null
                ? request.getDiscountAmount().setScale(2, RoundingMode.HALF_UP)
                : ZERO;
        recomputeTotalsAndItems(invoice, request.getItems(), discount);
    }

    /**
     * Recomputes all line-item and invoice-level monetary amounts server-side using HALF_UP scale 2.
     * Formula: totalAmount = max(0.00, subtotal - discountAmount + taxTotal), where
     * 0.00 <= discountAmount <= subtotal (pre-tax flat discount applied alongside line-item tax sum).
     */
    private void recomputeTotalsAndItems(
            Invoice invoice,
            List<InvoiceItemRequest> itemRequests,
            BigDecimal discountAmount
    ) {
        if (itemRequests == null || itemRequests.isEmpty()) {
            throw new IllegalArgumentException("At least one invoice line item is required");
        }
        if (discountAmount.signum() < 0) {
            throw new IllegalArgumentException("Discount amount must be non-negative");
        }

        BigDecimal subtotal = ZERO;
        BigDecimal taxTotal = ZERO;
        List<InvoiceItem> items = new ArrayList<>(itemRequests.size());

        for (int i = 0; i < itemRequests.size(); i++) {
            InvoiceItemRequest req = itemRequests.get(i);
            BigDecimal qty = req.getQuantity().setScale(3, RoundingMode.HALF_UP);
            BigDecimal unitPrice = req.getUnitPrice().setScale(2, RoundingMode.HALF_UP);
            BigDecimal taxRate = req.getTaxRate() != null
                    ? req.getTaxRate().setScale(2, RoundingMode.HALF_UP)
                    : ZERO;

            BigDecimal lineSubtotal = qty.multiply(unitPrice).setScale(2, RoundingMode.HALF_UP);
            BigDecimal lineTax = lineSubtotal.multiply(taxRate)
                    .divide(ONE_HUNDRED, 2, RoundingMode.HALF_UP);
            BigDecimal lineTotal = lineSubtotal.add(lineTax).setScale(2, RoundingMode.HALF_UP);

            subtotal = subtotal.add(lineSubtotal);
            taxTotal = taxTotal.add(lineTax);

            InvoiceItem item = new InvoiceItem();
            item.setProductId(req.getProductId());
            item.setSku(trimToNull(req.getSku()));
            item.setDescription(req.getDescription().trim());
            item.setUnit(trimToNull(req.getUnit()));
            item.setQuantity(qty);
            item.setUnitPrice(unitPrice);
            item.setTaxRate(taxRate);
            item.setLineSubtotal(lineSubtotal);
            item.setLineTax(lineTax);
            item.setLineTotal(lineTotal);
            item.setSortOrder(i);
            items.add(item);
        }

        subtotal = subtotal.setScale(2, RoundingMode.HALF_UP);
        taxTotal = taxTotal.setScale(2, RoundingMode.HALF_UP);
        BigDecimal discount = discountAmount.setScale(2, RoundingMode.HALF_UP);

        if (discount.compareTo(subtotal) > 0) {
            throw new IllegalArgumentException("Discount amount must not exceed subtotal");
        }

        BigDecimal totalAmount = subtotal.subtract(discount).add(taxTotal);
        if (totalAmount.signum() < 0) {
            totalAmount = ZERO;
        } else {
            totalAmount = totalAmount.setScale(2, RoundingMode.HALF_UP);
        }

        invoice.replaceItems(items);
        invoice.setSubtotal(subtotal);
        invoice.setDiscountAmount(discount);
        invoice.setTaxTotal(taxTotal);
        invoice.setTotalAmount(totalAmount);
    }

    private void enforceSingleCurrency(String requestedCurrency, UUID excludeInvoiceId) {
        Optional<Invoice> existing = excludeInvoiceId == null
                ? invoiceRepository.findFirstByStatusNotOrderByCreatedAtAscIdAsc(InvoiceStatus.VOID)
                : invoiceRepository.findFirstByStatusNotAndIdNotOrderByCreatedAtAscIdAsc(InvoiceStatus.VOID, excludeInvoiceId);
        if (existing.isPresent()) {
            String workspaceCurrency = existing.get().getCurrency();
            if (!workspaceCurrency.equals(requestedCurrency)) {
                throw new ConflictException("Workspace uses a single currency (" + workspaceCurrency + ")");
            }
        }
    }

    private Invoice findOrThrow(UUID id) {
        return invoiceRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Invoice not found with ID: " + id));
    }

    private Invoice findOrThrowForUpdate(UUID id) {
        return invoiceRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Invoice not found with ID: " + id));
    }

    private static Specification<Invoice> buildSearchSpecification(
            InvoiceStatus status,
            UUID customerId,
            String q,
            LocalDate from,
            LocalDate to,
            LocalDate today
    ) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (status != null) {
                if (status == InvoiceStatus.OVERDUE) {
                    predicates.add(root.get("status").in(InvoiceStatus.SENT, InvoiceStatus.PARTIAL, InvoiceStatus.OVERDUE));
                    predicates.add(cb.lessThan(root.get("dueDate"), today));
                    predicates.add(cb.lessThan(root.get("amountPaid"), root.get("totalAmount")));
                } else if (status == InvoiceStatus.SENT || status == InvoiceStatus.PARTIAL) {
                    predicates.add(cb.equal(root.get("status"), status));
                    predicates.add(cb.greaterThanOrEqualTo(root.get("dueDate"), today));
                } else {
                    predicates.add(cb.equal(root.get("status"), status));
                }
            }
            if (customerId != null) {
                predicates.add(cb.equal(root.get("customerId"), customerId));
            }
            String pattern = toLikePattern(q);
            if (pattern != null) {
                predicates.add(cb.or(
                        cb.like(cb.lower(cb.coalesce(root.get("invoiceNumber"), "")), pattern, '\\'),
                        cb.like(cb.lower(root.get("customerName")), pattern, '\\')
                ));
            }
            if (from != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("issueDate"), from));
            }
            if (to != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("issueDate"), to));
            }
            return predicates.isEmpty() ? cb.conjunction() : cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    private static void validateDates(LocalDate issueDate, LocalDate dueDate) {
        if (issueDate == null || dueDate == null) {
            throw new IllegalArgumentException("Issue date and due date are required");
        }
        if (dueDate.isBefore(issueDate)) {
            throw new IllegalArgumentException("Due date must not be before issue date");
        }
    }

    private static String normalizeCurrency(String currency) {
        String trimmed = trimToNull(currency);
        return trimmed != null ? trimmed.toUpperCase(Locale.ROOT) : DEFAULT_CURRENCY;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String requireUserSub() {
        String userId = TenantContext.getUserId();
        if (userId == null || userId.isBlank()) {
            throw new IllegalStateException("Authenticated user subject not set");
        }
        return userId;
    }

    private static String toLikePattern(String q) {
        if (q == null || q.isBlank()) {
            return null;
        }
        String escaped = q.trim().toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
        return "%" + escaped + "%";
    }
}
