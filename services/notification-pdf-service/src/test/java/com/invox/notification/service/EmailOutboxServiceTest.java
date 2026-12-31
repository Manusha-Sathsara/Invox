package com.invox.notification.service;

import com.invox.notification.dto.InvoiceIssuedEmailRequest;
import com.invox.notification.entity.EmailOutbox;
import com.invox.notification.entity.EmailStatus;
import com.invox.notification.queue.EmailOutboxQueue;
import com.invox.notification.repository.EmailOutboxRepository;
import com.invox.security.TenantContext;
import com.invox.security.WorkspaceRole;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EmailOutboxServiceTest {

    @AfterEach
    void clearTenantContext() {
        TenantContext.clear();
    }

    @Test
    void buildsBrandedInvoxInvoiceIssuedHtmlAndEscapesUntrustedFields() {
        UUID tenantId = UUID.randomUUID();
        UUID invoiceId = UUID.randomUUID();
        TenantContext.set(tenantId, "user-1", "owner@acme.test", WorkspaceRole.OWNER);

        EmailOutboxQueue queue = mock(EmailOutboxQueue.class);
        EmailOutboxRepository repository = mock(EmailOutboxRepository.class);
        when(queue.enqueue(any(), any(), any(), any(), any(), any())).thenAnswer(inv -> {
            EmailOutbox outbox = new EmailOutbox();
            outbox.setId(UUID.randomUUID());
            outbox.setTenantId(inv.getArgument(0));
            outbox.setIdempotencyKey(inv.getArgument(1));
            outbox.setRecipientEmail(inv.getArgument(2));
            outbox.setSubject(inv.getArgument(3));
            outbox.setBodyHtml(inv.getArgument(4));
            outbox.setInvoiceId(inv.getArgument(5));
            outbox.setStatus(EmailStatus.PENDING);
            return outbox;
        });

        EmailOutboxService service = new EmailOutboxService(queue, repository);
        service.enqueueInvoiceIssued(
                "idem-inv-1",
                new InvoiceIssuedEmailRequest(
                        invoiceId,
                        "INV-2027-0042",
                        "Buyer <b>Inc</b>",
                        "client@buyer.test",
                        "usd",
                        new BigDecimal("1250.50"),
                        LocalDate.of(2027, 1, 31),
                        "Please wire funds within 30 days <script>x</script>",
                        "Studio <Obsidian>"
                )
        );

        ArgumentCaptor<String> htmlCaptor = ArgumentCaptor.forClass(String.class);
        verify(queue).enqueue(any(), any(), any(), any(), htmlCaptor.capture(), any());
        String html = htmlCaptor.getValue();

        assertThat(html)
                .contains("#0B0B0E")
                .contains("#FF6B00")
                .contains("INVOICE ISSUED")
                .contains("INV-2027-0042")
                .contains("USD 1,250.50")
                .contains("2027-01-31")
                .contains("Buyer &lt;b&gt;Inc&lt;/b&gt;")
                .contains("Studio &lt;Obsidian&gt;")
                .doesNotContain("<script>x</script>");
    }
}
