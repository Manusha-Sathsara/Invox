package com.invox.payment.service;

import com.invox.payment.dto.PaymentRequest;
import com.invox.payment.dto.PaymentResponse;
import com.invox.payment.entity.Payment;
import com.invox.payment.multitenancy.TenantContext;
import com.invox.payment.repository.PaymentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentService {

    private final PaymentRepository paymentRepository;
    private final RestClient restClient;

    @Value("${invox.invoice-service-url:http://localhost:8084}")
    private String invoiceServiceUrl;

    @Transactional(readOnly = true)
    public List<PaymentResponse> getAllPayments() {
        String tenantId = getEffectiveTenantId();
        log.debug("Fetching all payments for tenant: {}", tenantId);
        return paymentRepository.findByTenantIdOrderByCreatedAtDesc(tenantId)
                .stream()
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<PaymentResponse> getPaymentsForInvoice(UUID invoiceId) {
        String tenantId = getEffectiveTenantId();
        return paymentRepository.findByInvoiceIdAndTenantIdOrderByCreatedAtDesc(invoiceId, tenantId)
                .stream()
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    @Transactional
    public PaymentResponse recordPayment(PaymentRequest request) {
        String tenantId = getEffectiveTenantId();
        log.info("Recording payment of {} for invoice {} (Tenant: {})", request.getAmount(), request.getInvoiceId(), tenantId);

        Payment payment = Payment.builder()
                .tenantId(tenantId)
                .invoiceId(request.getInvoiceId())
                .amount(request.getAmount())
                .currency(request.getCurrency() != null ? request.getCurrency() : "USD")
                .paymentMethod(request.getPaymentMethod() != null ? request.getPaymentMethod() : "CREDIT_CARD")
                .transactionRef(request.getTransactionRef() != null ? request.getTransactionRef() : "TXN-" + System.currentTimeMillis())
                .status("SUCCESS")
                .notes(request.getNotes())
                .paidAt(LocalDateTime.now())
                .build();

        Payment saved = paymentRepository.save(payment);

        // Notify invoice-service to update remaining balance and status
        try {
            String url = String.format("%s/api/v1/invoices/%s/record-payment", invoiceServiceUrl, request.getInvoiceId());
            restClient.post()
                    .uri(url)
                    .header("X-Tenant-Id", tenantId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "amount", request.getAmount(),
                            "paymentMethod", payment.getPaymentMethod(),
                            "transactionRef", payment.getTransactionRef()
                    ))
                    .retrieve()
                    .toBodilessEntity();
            log.info("Successfully synced payment with invoice-service for invoice: {}", request.getInvoiceId());
        } catch (Exception e) {
            log.warn("Notice: could not sync payment directly to invoice-service (URL: {}): {}", invoiceServiceUrl, e.getMessage());
        }

        return mapToResponse(saved);
    }

    private String getEffectiveTenantId() {
        String tenantId = TenantContext.getTenantId();
        return (tenantId != null && !tenantId.isBlank()) ? tenantId : "default-tenant";
    }

    private PaymentResponse mapToResponse(Payment payment) {
        return PaymentResponse.builder()
                .id(payment.getId())
                .tenantId(payment.getTenantId())
                .invoiceId(payment.getInvoiceId())
                .amount(payment.getAmount())
                .currency(payment.getCurrency())
                .paymentMethod(payment.getPaymentMethod())
                .transactionRef(payment.getTransactionRef())
                .status(payment.getStatus())
                .notes(payment.getNotes())
                .paidAt(payment.getPaidAt())
                .createdAt(payment.getCreatedAt())
                .build();
    }
}
