package com.invox.payment.dto;

import com.invox.payment.entity.Payment;
import com.invox.payment.entity.PaymentMethod;
import com.invox.payment.entity.PaymentStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PaymentResponse {
    private UUID id;
    private UUID tenantId;
    private UUID invoiceId;
    private String idempotencyKey;
    private BigDecimal amount;
    private PaymentMethod method;
    private String reference;
    private LocalDate paymentDate;
    private String notes;
    private PaymentStatus status;
    private int syncAttempts;
    private String lastSyncError;
    private String createdBySub;
    private Long version;
    private Instant createdAt;
    private Instant updatedAt;

    public static PaymentResponse from(Payment payment) {
        return PaymentResponse.builder()
                .id(payment.getId())
                .tenantId(payment.getTenantId())
                .invoiceId(payment.getInvoiceId())
                .idempotencyKey(payment.getIdempotencyKey())
                .amount(payment.getAmount())
                .method(payment.getMethod())
                .reference(payment.getReference())
                .paymentDate(payment.getPaymentDate())
                .notes(payment.getNotes())
                .status(payment.getStatus())
                .syncAttempts(payment.getSyncAttempts())
                .lastSyncError(payment.getLastSyncError())
                .createdBySub(payment.getCreatedBySub())
                .version(payment.getVersion())
                .createdAt(payment.getCreatedAt())
                .updatedAt(payment.getUpdatedAt())
                .build();
    }
}
