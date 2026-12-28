package com.invox.invoice.event;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InvoiceIssuedEvent {
    private UUID invoiceId;
    private String tenantId;
    private String invoiceNumber;
    private String customerName;
    private String customerEmail;
    private BigDecimal totalAmount;
    private String currency;
    private LocalDate dueDate;
}
