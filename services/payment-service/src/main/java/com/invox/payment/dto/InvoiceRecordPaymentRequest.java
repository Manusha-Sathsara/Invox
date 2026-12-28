package com.invox.payment.dto;

import java.math.BigDecimal;

/**
 * Matches {@code com.invox.invoice.dto.RecordPaymentRequest} field names for
 * {@code POST /api/v1/invoices/{invoiceId}/record-payment}.
 */
public record InvoiceRecordPaymentRequest(
        BigDecimal amount,
        String paymentMethod,
        String transactionRef
) {
}
