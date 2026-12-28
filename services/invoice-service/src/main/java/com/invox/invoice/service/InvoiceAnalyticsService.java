package com.invox.invoice.service;

import com.invox.invoice.dto.AnalyticsSummaryResponse;
import com.invox.invoice.dto.AnalyticsSummaryResponse.AgingBuckets;
import com.invox.invoice.dto.AnalyticsSummaryResponse.SeriesPoint;
import com.invox.invoice.dto.AnalyticsSummaryResponse.TopCustomer;
import com.invox.invoice.entity.Invoice;
import com.invox.invoice.entity.InvoiceStatus;
import com.invox.invoice.repository.InvoiceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class InvoiceAnalyticsService {

    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final BigDecimal ONE_HUNDRED = new BigDecimal("100.00");
    private static final Set<InvoiceStatus> EXCLUDED_STATUSES = Set.of(InvoiceStatus.DRAFT, InvoiceStatus.VOID);

    private final InvoiceRepository invoiceRepository;

    /**
     * Computes workspace invoice analytics (issue-date cohort basis for period totals and series;
     * live point-in-time basis for outstanding receivables, aging buckets, and top customers).
     * Excludes DRAFT and VOID invoices and relies on Hibernate 6 {@code @TenantId} isolation.
     */
    @Transactional(readOnly = true)
    public AnalyticsSummaryResponse getSummary(String rawRange) {
        String range = (rawRange == null || rawRange.isBlank()) ? "30d" : rawRange.trim().toLowerCase();
        LocalDate today = LocalDate.now();
        RangeWindow window = resolveWindow(range, today);

        List<Invoice> activeInvoices = invoiceRepository.findByStatusNotIn(EXCLUDED_STATUSES);

        String currency = resolveCurrency(activeInvoices);
        BigDecimal collectedTotal = ZERO;
        BigDecimal collectedPrevPeriod = ZERO;
        BigDecimal outstandingTotal = ZERO;
        BigDecimal overdueTotal = ZERO;
        long overdueCount = 0L;
        long invoiceCount = 0L;
        long paidCount = 0L;

        BigDecimal bucketCurrent = ZERO;
        BigDecimal bucket1To30 = ZERO;
        BigDecimal bucket31To60 = ZERO;
        BigDecimal bucket60Plus = ZERO;

        Map<String, BucketAccumulator> seriesMap = initSeriesBuckets(window);
        Map<UUID, CustomerAccumulator> customerMap = new LinkedHashMap<>();

        for (Invoice invoice : activeInvoices) {
            LocalDate issueDate = invoice.getIssueDate();
            BigDecimal total = scale2(invoice.getTotalAmount());
            BigDecimal paid = scale2(invoice.getAmountPaid());
            BigDecimal balance = scale2(invoice.balanceDue());

            if (!issueDate.isBefore(window.periodStart()) && !issueDate.isAfter(today)) {
                collectedTotal = collectedTotal.add(paid);
                invoiceCount++;
                if (invoice.effectiveStatus(today) == InvoiceStatus.PAID) {
                    paidCount++;
                }
                String label = window.monthly()
                        ? YearMonth.from(issueDate).toString()
                        : issueDate.toString();
                BucketAccumulator bucket = seriesMap.get(label);
                if (bucket != null) {
                    bucket.issued = bucket.issued.add(total);
                    bucket.collected = bucket.collected.add(paid);
                }
            } else if (!issueDate.isBefore(window.prevStart()) && !issueDate.isAfter(window.prevEnd())) {
                collectedPrevPeriod = collectedPrevPeriod.add(paid);
            }

            if (balance.signum() > 0) {
                outstandingTotal = outstandingTotal.add(balance);
                long daysPastDue = ChronoUnit.DAYS.between(invoice.getDueDate(), today);
                if (daysPastDue <= 0) {
                    bucketCurrent = bucketCurrent.add(balance);
                } else {
                    overdueTotal = overdueTotal.add(balance);
                    overdueCount++;
                    if (daysPastDue <= 30) {
                        bucket1To30 = bucket1To30.add(balance);
                    } else if (daysPastDue <= 60) {
                        bucket31To60 = bucket31To60.add(balance);
                    } else {
                        bucket60Plus = bucket60Plus.add(balance);
                    }
                }
            }

            CustomerAccumulator customer = customerMap.computeIfAbsent(
                    invoice.getCustomerId(),
                    id -> new CustomerAccumulator(id, invoice.getCustomerName(), issueDate)
            );
            customer.totalInvoiced = customer.totalInvoiced.add(total);
            customer.outstanding = customer.outstanding.add(balance);
            if (!issueDate.isBefore(customer.latestIssueDate)) {
                customer.customerName = invoice.getCustomerName();
                customer.latestIssueDate = issueDate;
            }
        }

        BigDecimal paidRate = invoiceCount == 0
                ? ZERO
                : BigDecimal.valueOf(paidCount)
                        .multiply(ONE_HUNDRED)
                        .divide(BigDecimal.valueOf(invoiceCount), 2, RoundingMode.HALF_UP);

        List<SeriesPoint> series = seriesMap.entrySet().stream()
                .map(entry -> new SeriesPoint(entry.getKey(), entry.getValue().issued, entry.getValue().collected))
                .toList();

        List<TopCustomer> topCustomers = customerMap.values().stream()
                .sorted(Comparator
                        .comparing((CustomerAccumulator c) -> c.totalInvoiced).reversed()
                        .thenComparing(Comparator.comparing((CustomerAccumulator c) -> c.outstanding).reversed())
                        .thenComparing(c -> c.customerName, String.CASE_INSENSITIVE_ORDER))
                .limit(5)
                .map(c -> new TopCustomer(c.customerId, c.customerName, c.totalInvoiced, c.outstanding))
                .toList();

        return AnalyticsSummaryResponse.builder()
                .currency(currency)
                .range(range)
                .collectedTotal(collectedTotal)
                .collectedPrevPeriod(collectedPrevPeriod)
                .outstandingTotal(outstandingTotal)
                .overdueTotal(overdueTotal)
                .overdueCount(overdueCount)
                .paidRate(paidRate)
                .invoiceCount(invoiceCount)
                .series(series)
                .agingBuckets(new AgingBuckets(bucketCurrent, bucket1To30, bucket31To60, bucket60Plus))
                .topCustomers(topCustomers)
                .build();
    }

    private String resolveCurrency(List<Invoice> activeInvoices) {
        if (!activeInvoices.isEmpty()) {
            return activeInvoices.stream()
                    .min(Comparator.comparing(Invoice::getCreatedAt).thenComparing(Invoice::getId))
                    .map(Invoice::getCurrency)
                    .orElse("USD");
        }
        return invoiceRepository.findFirstByStatusNotOrderByCreatedAtAscIdAsc(InvoiceStatus.VOID)
                .or(invoiceRepository::findFirstByOrderByCreatedAtAscIdAsc)
                .map(Invoice::getCurrency)
                .orElse("USD");
    }

    private static RangeWindow resolveWindow(String range, LocalDate today) {
        return switch (range) {
            case "30d" -> {
                LocalDate start = today.minusDays(29);
                yield new RangeWindow(start, today, start.minusDays(30), start.minusDays(1), false);
            }
            case "6m" -> {
                YearMonth current = YearMonth.from(today);
                LocalDate start = current.minusMonths(5).atDay(1);
                yield new RangeWindow(start, today, current.minusMonths(11).atDay(1), start.minusDays(1), true);
            }
            case "12m" -> {
                YearMonth current = YearMonth.from(today);
                LocalDate start = current.minusMonths(11).atDay(1);
                yield new RangeWindow(start, today, current.minusMonths(23).atDay(1), start.minusDays(1), true);
            }
            default -> throw new IllegalArgumentException("Unsupported analytics range '" + range + "'. Use 30d, 6m, or 12m.");
        };
    }

    private static Map<String, BucketAccumulator> initSeriesBuckets(RangeWindow window) {
        Map<String, BucketAccumulator> map = new LinkedHashMap<>();
        if (window.monthly()) {
            YearMonth cursor = YearMonth.from(window.periodStart());
            YearMonth end = YearMonth.from(window.today());
            while (!cursor.isAfter(end)) {
                map.put(cursor.toString(), new BucketAccumulator());
                cursor = cursor.plusMonths(1);
            }
        } else {
            LocalDate cursor = window.periodStart();
            while (!cursor.isAfter(window.today())) {
                map.put(cursor.toString(), new BucketAccumulator());
                cursor = cursor.plusDays(1);
            }
        }
        return map;
    }

    private static BigDecimal scale2(BigDecimal value) {
        return value != null ? value.setScale(2, RoundingMode.HALF_UP) : ZERO;
    }

    private record RangeWindow(
            LocalDate periodStart,
            LocalDate today,
            LocalDate prevStart,
            LocalDate prevEnd,
            boolean monthly
    ) {
    }

    private static final class BucketAccumulator {
        BigDecimal issued = ZERO;
        BigDecimal collected = ZERO;
    }

    private static final class CustomerAccumulator {
        final UUID customerId;
        String customerName;
        LocalDate latestIssueDate;
        BigDecimal totalInvoiced = ZERO;
        BigDecimal outstanding = ZERO;

        CustomerAccumulator(UUID customerId, String customerName, LocalDate latestIssueDate) {
            this.customerId = customerId;
            this.customerName = customerName;
            this.latestIssueDate = latestIssueDate;
        }
    }
}
