package com.invox.invoice.controller;

import com.invox.invoice.dto.AnalyticsSummaryResponse;
import com.invox.invoice.dto.InvoiceRequest;
import com.invox.invoice.dto.InvoiceResponse;
import com.invox.invoice.dto.RecordPaymentRequest;
import com.invox.invoice.entity.InvoiceStatus;
import com.invox.invoice.service.InvoiceAnalyticsService;
import com.invox.invoice.service.InvoiceService;
import com.invox.invoice.service.TenantCurrencyLockClient;
import com.invox.security.CorrelationIdFilter;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/invoices")
@RequiredArgsConstructor
public class InvoiceController {

    private final InvoiceService invoiceService;
    private final InvoiceAnalyticsService analyticsService;
    private final TenantCurrencyLockClient currencyLockClient;

    @GetMapping({"", "/"})
    @PreAuthorize("hasAuthority('invoices:read')")
    public ResponseEntity<Page<InvoiceResponse>> getInvoices(
            @RequestParam(required = false) InvoiceStatus status,
            @RequestParam(required = false) UUID customerId,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        return ResponseEntity.ok(invoiceService.getInvoices(status, customerId, q, from, to, pageable));
    }

    @GetMapping("/analytics/summary")
    @PreAuthorize("hasAuthority('invoices:read')")
    public ResponseEntity<AnalyticsSummaryResponse> getAnalyticsSummary(
            @RequestParam(defaultValue = "30d") String range
    ) {
        return ResponseEntity.ok(analyticsService.getSummary(range));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('invoices:read')")
    public ResponseEntity<InvoiceResponse> getInvoiceById(@PathVariable UUID id) {
        return ResponseEntity.ok(invoiceService.getInvoiceById(id));
    }

    @PostMapping({"", "/"})
    @PreAuthorize("hasAuthority('invoices:write')")
    public ResponseEntity<InvoiceResponse> createInvoice(@Valid @RequestBody InvoiceRequest request) {
        InvoiceResponse created = invoiceService.createInvoice(request);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(created.getId())
                .toUri();
        return ResponseEntity.created(location).body(created);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('invoices:write')")
    public ResponseEntity<InvoiceResponse> updateInvoice(
            @PathVariable UUID id,
            @Valid @RequestBody InvoiceRequest request
    ) {
        return ResponseEntity.ok(invoiceService.updateInvoice(id, request));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('invoices:write')")
    public ResponseEntity<Void> deleteInvoice(@PathVariable UUID id) {
        invoiceService.deleteInvoice(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/issue")
    @PreAuthorize("hasAuthority('invoices:issue')")
    public ResponseEntity<InvoiceResponse> issueInvoice(
            @PathVariable UUID id,
            @RequestHeader(value = "X-JWT-Assertion", required = false) String apimAssertion,
            @RequestHeader(value = "X-Workspace-Token", required = false) String workspaceToken
    ) {
        InvoiceResponse issued = invoiceService.issueInvoice(id);
        // Invoked after issue transaction commits so no DB connection/row lock is held during outbound HTTP I/O.
        currencyLockClient.lockCurrencyBestEffort(
                issued.getId(),
                issued.getTenantId(),
                apimAssertion,
                workspaceToken,
                MDC.get(CorrelationIdFilter.MDC_KEY)
        );
        return ResponseEntity.ok(issued);
    }

    @PostMapping("/{id}/void")
    @PreAuthorize("hasAuthority('invoices:void')")
    public ResponseEntity<InvoiceResponse> voidInvoice(@PathVariable UUID id) {
        return ResponseEntity.ok(invoiceService.voidInvoice(id));
    }

    @PostMapping("/{id}/duplicate")
    @PreAuthorize("hasAuthority('invoices:write')")
    public ResponseEntity<InvoiceResponse> duplicateInvoice(@PathVariable UUID id) {
        InvoiceResponse cloned = invoiceService.duplicateInvoice(id);
        URI location = ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/api/v1/invoices/{id}")
                .buildAndExpand(cloned.getId())
                .toUri();
        return ResponseEntity.created(location).body(cloned);
    }

    @PostMapping("/{id}/record-payment")
    @PreAuthorize("hasAuthority('payments:record')")
    public ResponseEntity<InvoiceResponse> recordPayment(
            @PathVariable UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody RecordPaymentRequest request
    ) {
        return ResponseEntity.ok(invoiceService.recordPayment(id, request, idempotencyKey));
    }
}
