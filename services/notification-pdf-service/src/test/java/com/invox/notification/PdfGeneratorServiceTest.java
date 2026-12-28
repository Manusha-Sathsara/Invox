package com.invox.notification;

import com.invox.notification.dto.InvoiceItemSnapshot;
import com.invox.notification.dto.InvoiceSnapshot;
import com.invox.notification.service.PdfGeneratorService;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PdfGeneratorServiceTest {

    private final PdfGeneratorService generator = new PdfGeneratorService();

    @Test
    void rendersCorporateInvoiceWithAllLineItemsDiscountSummaryAndFooter() throws Exception {
        InvoiceSnapshot snapshot = InvoiceSnapshot.builder()
                .id(UUID.randomUUID())
                .tenantId(UUID.randomUUID())
                .workspaceName("Northwind Studio")
                .invoiceNumber("INV-2026-0042")
                .customerName("Acme Global Corp")
                .customerEmail("ap@acme.example")
                .customerAddress("100 Market Street\nSan Francisco, CA 94105")
                .currency("USD")
                .status("PARTIALLY_PAID")
                .issueDate(LocalDate.of(2026, 12, 1))
                .dueDate(LocalDate.of(2026, 12, 31))
                .subtotal(new BigDecimal("2500.00"))
                .discountAmount(new BigDecimal("200.00"))
                .taxTotal(new BigDecimal("230.00"))
                .totalAmount(new BigDecimal("2530.00"))
                .amountPaid(new BigDecimal("1000.00"))
                .balanceDue(new BigDecimal("1530.00"))
                .notes("Thank you for partnering with Northwind.")
                .paymentInstructions("Wire to Account #987654321, Routing 021000021.")
                .version(2L)
                .items(List.of(
                        InvoiceItemSnapshot.builder()
                                .description("Platform Architecture Retainer")
                                .sku("SVC-ARCH")
                                .unit("hrs")
                                .quantity(new BigDecimal("10"))
                                .unitPrice(new BigDecimal("150.00"))
                                .taxRate(new BigDecimal("10"))
                                .lineSubtotal(new BigDecimal("1500.00"))
                                .lineTax(new BigDecimal("150.00"))
                                .lineTotal(new BigDecimal("1650.00"))
                                .sortOrder(2)
                                .build(),
                        InvoiceItemSnapshot.builder()
                                .description("Cloud Security Audit Workshop")
                                .sku("SVC-SEC")
                                .unit("day")
                                .quantity(new BigDecimal("1"))
                                .unitPrice(new BigDecimal("1000.00"))
                                .taxRate(new BigDecimal("8"))
                                .lineSubtotal(new BigDecimal("1000.00"))
                                .lineTax(new BigDecimal("80.00"))
                                .lineTotal(new BigDecimal("1080.00"))
                                .sortOrder(1)
                                .build()
                ))
                .build();

        byte[] pdf = generator.generateInvoicePdf(snapshot);

        assertThat(new String(pdf, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");

        String text = extractAllText(pdf);
        assertThat(text)
                .contains("Northwind Studio")
                .contains("INVOICE")
                .contains("INV-2026-0042")
                .contains("PARTIALLY PAID")
                .contains("Acme Global Corp")
                .contains("ap@acme.example")
                .contains("100 Market Street")
                .contains("Cloud Security Audit Workshop")
                .contains("Platform Architecture Retainer")
                .contains("USD 2,500.00")
                .contains("-USD 200.00")
                .contains("USD 230.00")
                .contains("USD 2,530.00")
                .contains("USD 1,000.00")
                .contains("USD 1,530.00")
                .contains("Thank you for partnering with Northwind.")
                .contains("Wire to Account #987654321");

        // Verify sortOrder was respected: sortOrder=1 appears before sortOrder=2
        assertThat(text.indexOf("Cloud Security Audit Workshop"))
                .isLessThan(text.indexOf("Platform Architecture Retainer"));
    }

    @Test
    void handlesEmptyItemsAndNullOptionalFieldsWithoutNpe() throws Exception {
        InvoiceSnapshot minimal = InvoiceSnapshot.builder()
                .invoiceNumber("INV-2026-0001")
                .customerName("Minimal Buyer")
                .totalAmount(new BigDecimal("0.00"))
                .build();

        byte[] pdf = generator.generateInvoicePdf(minimal);

        assertThat(new String(pdf, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
        String text = extractAllText(pdf);
        assertThat(text)
                .contains("INV-2026-0001")
                .contains("Minimal Buyer")
                .contains("No line items recorded.")
                .contains("USD 0.00")
                .doesNotContain("Discount");
    }

    @Test
    void rejectsNullInvoiceSnapshot() {
        assertThatThrownBy(() -> generator.generateInvoicePdf(null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static String extractAllText(byte[] pdf) throws Exception {
        try (PdfReader reader = new PdfReader(pdf)) {
            PdfTextExtractor extractor = new PdfTextExtractor(reader);
            StringBuilder sb = new StringBuilder();
            for (int page = 1; page <= reader.getNumberOfPages(); page++) {
                sb.append(extractor.getTextFromPage(page)).append('\n');
            }
            return sb.toString();
        }
    }
}
