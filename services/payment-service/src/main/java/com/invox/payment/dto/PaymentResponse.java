package com.invox.payment.dto;

import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PaymentResponse {
    private UUID id;
    private String tenantId;
    private UUID invoiceId;
    private BigDecimal amount;
    private String currency;
    private String paymentMethod;
    private String transactionRef;
    private String status;
    private String notes;
    private LocalDateTime paidAt;
    private LocalDateTime createdAt;
}
