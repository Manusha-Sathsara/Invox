package com.invox.notification.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.invox.notification.dto.InvoiceIssuedEmailRequest;
import com.invox.notification.dto.InvoiceItemSnapshot;
import com.invox.notification.dto.InvoiceSnapshot;
import com.invox.notification.entity.EmailOutbox;
import com.invox.notification.entity.EmailStatus;
import com.invox.notification.exception.ConflictException;
import com.invox.notification.queue.EmailOutboxQueue;
import com.invox.notification.repository.EmailOutboxRepository;
import com.invox.security.TenantContext;
import com.invox.security.WorkspaceRole;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EmailOutboxServiceTest {

    private UUID tenantId;
    private UUID invoiceId;
    private EmailOutboxQueue queue;
    private EmailOutboxRepository repository;
    private InvoiceReadClient invoiceReadClient;
    private TenantReadClient tenantReadClient;
    private ObjectMapper objectMapper;
    private EmailOutboxService service;

    @BeforeEach
    void setUp() {
        tenantId = UUID.randomUUID();
        invoiceId = UUID.randomUUID();
        TenantContext.set(tenantId, "user-1", "owner@acme.test", WorkspaceRole.OWNER);

        queue = mock(EmailOutboxQueue.class);
        repository = mock(EmailOutboxRepository.class);
        invoiceReadClient = mock(InvoiceReadClient.class);
        tenantReadClient = mock(TenantReadClient.class);
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

        when(queue.enqueue(any(), any(), any(), any(), any(), any(), any(), any())).thenAnswer(inv -> {
            EmailOutbox outbox = new EmailOutbox();
            outbox.setId(UUID.randomUUID());
            outbox.setTenantId(inv.getArgument(0));
            outbox.setIdempotencyKey(inv.getArgument(1));
            outbox.setRecipientEmail(inv.getArgument(2));
            outbox.setSubject(inv.getArgument(3));
            outbox.setBodyHtml(inv.getArgument(4));
            outbox.setInvoiceId(inv.getArgument(5));
            outbox.setInvoiceSnapshotJson(inv.getArgument(6));
            outbox.setAttachmentFilename(inv.getArgument(7));
            outbox.setStatus(EmailStatus.PENDING);
            return outbox;
        });

        service = new EmailOutboxService(queue, repository, invoiceReadClient, tenantReadClient, objectMapper);
    }

    @AfterEach
    void clearTenantContext() {
        TenantContext.clear();
    }

    @Test
    void rendersGmailSafeStyledHtmlInvoiceFromAuthoritativeSnapshotAndIgnoresClientTampering() {
        InvoiceSnapshot snapshot = sampleSnapshot("SENT", "INV-2027-0042", "client@buyer.test");
        when(invoiceReadClient.fetchInvoice(invoiceId, tenantId, "apim", "ws", "corr")).thenReturn(snapshot);
        when(tenantReadClient.resolveWorkspaceName("apim", "ws", "corr")).thenReturn(Optional.of("Studio <Obsidian>"));

        // Client submits spoofed totalAmount & workspaceName; service must ignore both in favor of authoritative data
        InvoiceIssuedEmailRequest request = new InvoiceIssuedEmailRequest(
                invoiceId,
                "SPOOF-000",
                "Spoofed Buyer",
                "client@buyer.test",
                "EUR",
                new BigDecimal("0.01"),
                LocalDate.of(2099, 1, 1),
                "Spoofed note",
                "Spoofed Co",
                true
        );

        var response = service.enqueueInvoiceIssued("idem-1", request, "apim", "ws", "corr");

        ArgumentCaptor<String> subjectCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> htmlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> snapshotJsonCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> filenameCaptor = ArgumentCaptor.forClass(String.class);
        verify(queue).enqueue(
                eq(tenantId),
                eq("idem-1"),
                eq("client@buyer.test"),
                subjectCaptor.capture(),
                htmlCaptor.capture(),
                eq(invoiceId),
                snapshotJsonCaptor.capture(),
                filenameCaptor.capture()
        );

        assertThat(subjectCaptor.getValue()).isEqualTo("Invoice INV-2027-0042 from Studio <Obsidian>");
        assertThat(filenameCaptor.getValue()).isEqualTo("INV-2027-0042.pdf");
        assertThat(snapshotJsonCaptor.getValue()).contains("\"workspaceName\":\"Studio <Obsidian>\"");
        assertThat(response.hasAttachment()).isTrue();
        assertThat(response.attachmentFilename()).isEqualTo("INV-2027-0042.pdf");

        String html = htmlCaptor.getValue();
        assertThat(html)
                .contains("#0B0B0E")
                .contains("#FF6B00")
                .contains("INVOICE ISSUED")
                .contains("INV-2027-0042")
                .contains("Cloud Architecture Retainer")
                .contains("USD 1,250.50")
                .contains("2027-01-31")
                .contains("Buyer &lt;b&gt;Inc&lt;/b&gt;")
                .contains("Studio &lt;Obsidian&gt;")
                .contains("PDF copy attached")
                .contains("INV-2027-0042.pdf")
                .doesNotContain("SPOOF-000")
                .doesNotContain("0.01")
                .doesNotContain("Spoofed")
                .doesNotContain("<script>x</script>")
                .doesNotContain("var(--")
                .doesNotContain("display:flex")
                .doesNotContain("display:grid");
    }

    @Test
    void rejectsRecipientEmailMismatchAndBlankSnapshotEmailRegardlessOfAttachPdf() {
        InvoiceSnapshot snapshot = sampleSnapshot("SENT", "INV-2027-0043", "real@buyer.test");
        when(invoiceReadClient.fetchInvoice(invoiceId, tenantId, "apim", "ws", "corr")).thenReturn(snapshot);

        // Mismatch rejected for BOTH attachPdf=true and attachPdf=false
        for (Boolean attachPdf : List.of(Boolean.TRUE, Boolean.FALSE)) {
            InvoiceIssuedEmailRequest mismatch = new InvoiceIssuedEmailRequest(
                    invoiceId, null, null, "attacker@evil.test", null, null, null, null, null, attachPdf
            );
            assertThatThrownBy(() -> service.enqueueInvoiceIssued("idem-m-" + attachPdf, mismatch, "apim", "ws", "corr"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Recipient email must match");
        }

        // Blank customerEmail on snapshot rejected for BOTH attachPdf=true and attachPdf=false
        InvoiceSnapshot noEmailSnapshot = sampleSnapshot("SENT", "INV-2027-0044", "   ");
        when(invoiceReadClient.fetchInvoice(invoiceId, tenantId, "apim", "ws", "corr")).thenReturn(noEmailSnapshot);
        for (Boolean attachPdf : List.of(Boolean.TRUE, Boolean.FALSE)) {
            InvoiceIssuedEmailRequest req = new InvoiceIssuedEmailRequest(
                    invoiceId, null, null, "any@buyer.test", null, null, null, null, null, attachPdf
            );
            assertThatThrownBy(() -> service.enqueueInvoiceIssued("idem-b-" + attachPdf, req, "apim", "ws", "corr"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("no customer email");
        }
    }

    @Test
    void rejectsDraftAndVoidInvoicesRegardlessOfAttachPdf() {
        for (String blockedStatus : List.of("DRAFT", "VOID")) {
            InvoiceSnapshot snapshot = sampleSnapshot(blockedStatus, "INV-2027-0045", "client@buyer.test");
            when(invoiceReadClient.fetchInvoice(invoiceId, tenantId, "apim", "ws", "corr")).thenReturn(snapshot);
            for (Boolean attachPdf : List.of(Boolean.TRUE, Boolean.FALSE)) {
                InvoiceIssuedEmailRequest req = new InvoiceIssuedEmailRequest(
                        invoiceId, null, null, "client@buyer.test", null, null, null, null, null, attachPdf
                );
                assertThatThrownBy(() -> service.enqueueInvoiceIssued("idem-" + blockedStatus + "-" + attachPdf, req, "apim", "ws", "corr"))
                        .isInstanceOf(ConflictException.class)
                        .hasMessageContaining("Only issued invoices");
            }
        }
    }

    @Test
    void derivesDynamicStatusBadgeAndSubjectForSentPartialOverduePaid() {
        when(tenantReadClient.resolveWorkspaceName("apim", "ws", "corr")).thenReturn(Optional.of("Acme Studio"));

        assertStatusPresentation("SENT", "INVOICE ISSUED", "Invoice INV-1 from Acme Studio");
        assertStatusPresentation("PARTIAL", "INVOICE &middot; PARTIAL", "Invoice INV-1 (Partial Balance) from Acme Studio");
        assertStatusPresentation("OVERDUE", "INVOICE &middot; OVERDUE", "Overdue Invoice INV-1 from Acme Studio");
        assertStatusPresentation("PAID", "INVOICE &middot; PAID", "Payment Receipt — Invoice INV-1 from Acme Studio");
    }

    @Test
    void omitsAttachmentFieldsWhenAttachPdfIsFalseWhileStillUsingAuthoritativeSnapshot() {
        InvoiceSnapshot snapshot = sampleSnapshot("SENT", "INV-2027-0050", "client@buyer.test");
        when(invoiceReadClient.fetchInvoice(invoiceId, tenantId, "apim", "ws", "corr")).thenReturn(snapshot);
        when(tenantReadClient.resolveWorkspaceName("apim", "ws", "corr")).thenReturn(Optional.empty());

        InvoiceIssuedEmailRequest req = new InvoiceIssuedEmailRequest(
                invoiceId, null, null, "client@buyer.test", null, null, null, null, "Fallback Co", false
        );

        var response = service.enqueueInvoiceIssued("idem-no-pdf", req, "apim", "ws", "corr");

        ArgumentCaptor<String> htmlCaptor = ArgumentCaptor.forClass(String.class);
        verify(queue).enqueue(
                eq(tenantId),
                eq("idem-no-pdf"),
                eq("client@buyer.test"),
                eq("Invoice INV-2027-0050 from Fallback Co"),
                htmlCaptor.capture(),
                eq(invoiceId),
                eq(null),
                eq(null)
        );
        assertThat(response.hasAttachment()).isFalse();
        assertThat(response.attachmentFilename()).isNull();
        assertThat(htmlCaptor.getValue())
                .contains("USD 1,250.50")
                .contains("Cloud Architecture Retainer")
                .doesNotContain("PDF copy attached");
    }

    @Test
    void sanitizesAttachmentFilenameAgainstHeaderInjection() {
        InvoiceSnapshot snapshot = sampleSnapshot("SENT", "INV/2027\r\n;\"bad..\\name", "client@buyer.test");
        when(invoiceReadClient.fetchInvoice(invoiceId, tenantId, "apim", "ws", "corr")).thenReturn(snapshot);
        when(tenantReadClient.resolveWorkspaceName("apim", "ws", "corr")).thenReturn(Optional.of("Acme"));

        InvoiceIssuedEmailRequest req = new InvoiceIssuedEmailRequest(
                invoiceId, null, null, null, null, null, null, null, null, true
        );

        var response = service.enqueueInvoiceIssued("idem-san", req, "apim", "ws", "corr");

        assertThat(response.attachmentFilename())
                .endsWith(".pdf")
                .matches("^[A-Za-z0-9._-]+$")
                .doesNotContain("\r")
                .doesNotContain("\n")
                .doesNotContain("..")
                .doesNotContain("/")
                .doesNotContain("\\");
    }

    private void assertStatusPresentation(String status, String expectedBadge, String expectedSubject) {
        InvoiceSnapshot snapshot = sampleSnapshot(status, "INV-1", "client@buyer.test");
        when(invoiceReadClient.fetchInvoice(invoiceId, tenantId, "apim", "ws", "corr")).thenReturn(snapshot);

        InvoiceIssuedEmailRequest req = new InvoiceIssuedEmailRequest(
                invoiceId, null, null, "client@buyer.test", null, null, null, null, null, true
        );
        service.enqueueInvoiceIssued("idem-" + status, req, "apim", "ws", "corr");

        ArgumentCaptor<String> subjectCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> htmlCaptor = ArgumentCaptor.forClass(String.class);
        verify(queue).enqueue(
                eq(tenantId),
                eq("idem-" + status),
                eq("client@buyer.test"),
                subjectCaptor.capture(),
                htmlCaptor.capture(),
                eq(invoiceId),
                any(),
                any()
        );
        assertThat(subjectCaptor.getValue()).isEqualTo(expectedSubject);
        assertThat(htmlCaptor.getValue()).contains(expectedBadge);
    }

    private InvoiceSnapshot sampleSnapshot(String status, String invoiceNumber, String customerEmail) {
        return InvoiceSnapshot.builder()
                .id(invoiceId)
                .tenantId(tenantId)
                .invoiceNumber(invoiceNumber)
                .customerName("Buyer <b>Inc</b>")
                .customerEmail(customerEmail)
                .customerAddress("100 Market St, San Francisco, CA")
                .currency("USD")
                .status(status)
                .issueDate(LocalDate.of(2027, 1, 1))
                .dueDate(LocalDate.of(2027, 1, 31))
                .subtotal(new BigDecimal("1150.00"))
                .discountAmount(new BigDecimal("0.00"))
                .taxTotal(new BigDecimal("100.50"))
                .totalAmount(new BigDecimal("1250.50"))
                .amountPaid(new BigDecimal("0.00"))
                .balanceDue(new BigDecimal("1250.50"))
                .notes("Please wire funds within 30 days <script>x</script>")
                .paymentInstructions("Bank: Invox Trust · Account #12345")
                .version(2L)
                .items(List.of(
                        InvoiceItemSnapshot.builder()
                                .description("Cloud Architecture Retainer")
                                .sku("SVC-ARCH")
                                .unit("hrs")
                                .quantity(new BigDecimal("10"))
                                .unitPrice(new BigDecimal("115.00"))
                                .taxRate(new BigDecimal("8.74"))
                                .lineSubtotal(new BigDecimal("1150.00"))
                                .lineTax(new BigDecimal("100.50"))
                                .lineTotal(new BigDecimal("1250.50"))
                                .sortOrder(0)
                                .build()
                ))
                .build();
    }
}
