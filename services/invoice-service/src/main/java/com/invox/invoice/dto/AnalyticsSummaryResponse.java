package com.invox.invoice.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AnalyticsSummaryResponse {

    private String currency;
    private String range;
    private BigDecimal collectedTotal;
    private BigDecimal collectedPrevPeriod;
    private BigDecimal outstandingTotal;
    private BigDecimal overdueTotal;
    private long overdueCount;
    private BigDecimal paidRate;
    private long invoiceCount;
    private List<SeriesPoint> series;
    private AgingBuckets agingBuckets;
    private List<TopCustomer> topCustomers;

    public record SeriesPoint(
            String label,
            BigDecimal issued,
            BigDecimal collected
    ) {
    }

    public record AgingBuckets(
            BigDecimal current,
            BigDecimal days1To30,
            BigDecimal days31To60,
            BigDecimal days60Plus
    ) {
    }

    public record TopCustomer(
            UUID customerId,
            String customerName,
            BigDecimal totalInvoiced,
            BigDecimal outstanding
    ) {
    }
}
