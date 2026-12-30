package com.invox.payment.controller;

import com.invox.payment.dto.PaymentRequest;
import com.invox.payment.dto.PaymentResponse;
import com.invox.payment.entity.PaymentMethod;
import com.invox.payment.entity.PaymentStatus;
import com.invox.payment.service.PaymentService;
import com.invox.payment.service.PaymentService.PaymentResult;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/payments")
@RequiredArgsConstructor
public class PaymentController {

    private final PaymentService paymentService;

    @GetMapping({"", "/"})
    @PreAuthorize("hasAuthority('payments:read')")
    public ResponseEntity<Page<PaymentResponse>> getPayments(
            @RequestParam(required = false) UUID invoiceId,
            @RequestParam(required = false) PaymentStatus status,
            @RequestParam(required = false) PaymentMethod method,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        return ResponseEntity.ok(paymentService.getPayments(invoiceId, status, method, from, to, pageable));
    }

    @GetMapping("/invoice/{invoiceId}")
    @PreAuthorize("hasAuthority('payments:read')")
    public ResponseEntity<List<PaymentResponse>> getPaymentsForInvoice(@PathVariable UUID invoiceId) {
        return ResponseEntity.ok(paymentService.getPaymentsForInvoice(invoiceId));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('payments:read')")
    public ResponseEntity<PaymentResponse> getPaymentById(@PathVariable UUID id) {
        return ResponseEntity.ok(paymentService.getPaymentById(id));
    }

    @PostMapping({"", "/"})
    @PreAuthorize("hasAuthority('payments:record')")
    public ResponseEntity<PaymentResponse> recordPayment(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestHeader(value = "X-JWT-Assertion", required = false) String apimAssertion,
            @RequestHeader(value = "X-Workspace-Token", required = false) String workspaceToken,
            @Valid @RequestBody PaymentRequest request
    ) {
        PaymentResult result = paymentService.recordPayment(
                request,
                idempotencyKey,
                apimAssertion,
                workspaceToken,
                MDC.get(CorrelationIdFilter.MDC_KEY)
        );
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(result.status());
        if (result.created()) {
            URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                    .path("/{id}")
                    .buildAndExpand(result.response().getId())
                    .toUri();
            builder.location(location);
        }
        return builder.body(result.response());
    }

    @PostMapping("/{id}/retry-sync")
    @PreAuthorize("hasAuthority('payments:record')")
    public ResponseEntity<PaymentResponse> retrySync(
            @PathVariable UUID id,
            @RequestHeader(value = "X-JWT-Assertion", required = false) String apimAssertion,
            @RequestHeader(value = "X-Workspace-Token", required = false) String workspaceToken
    ) {
        PaymentResult result = paymentService.retrySync(
                id,
                apimAssertion,
                workspaceToken,
                MDC.get(CorrelationIdFilter.MDC_KEY)
        );
        return ResponseEntity.status(result.status()).body(result.response());
    }
}
