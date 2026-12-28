package com.invox.notification.service;

import com.invox.notification.dto.EmailOutboxResponse;
import com.invox.notification.dto.InvoiceIssuedEmailRequest;
import com.invox.notification.entity.EmailOutbox;
import com.invox.notification.queue.EmailOutboxQueue;
import com.invox.notification.repository.EmailOutboxRepository;
import com.invox.security.TenantContext;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class EmailOutboxService {

    private static final UUID NIL_TENANT = new UUID(0L, 0L);

    private final EmailOutboxQueue emailOutboxQueue;
    private final EmailOutboxRepository emailOutboxRepository;

    public EmailOutboxResponse enqueueInvoiceIssued(String headerIdempotencyKey, InvoiceIssuedEmailRequest request) {
        UUID tenantId = requireTenantId();
        String idempotencyKey = resolveIdempotencyKey(headerIdempotencyKey, request);

        String workspaceName = hasText(request.workspaceName()) ? request.workspaceName().trim() : "Invox";
        String invoiceNumber = request.invoiceNumber().trim();
        String customerName = hasText(request.customerName()) ? request.customerName().trim() : "Customer";
        String currency = hasText(request.currency()) ? request.currency().trim().toUpperCase(Locale.ROOT) : "USD";

        String subject = "Invoice " + sanitizeHeaderValue(invoiceNumber) + " from " + sanitizeHeaderValue(workspaceName);
        String bodyHtml = buildInvoiceIssuedHtml(workspaceName, invoiceNumber, customerName, currency, request);

        EmailOutbox email = emailOutboxQueue.enqueue(
                tenantId,
                idempotencyKey,
                request.customerEmail().trim(),
                subject,
                bodyHtml,
                request.invoiceId()
        );
        return EmailOutboxResponse.from(email);
    }

    @Transactional(readOnly = true)
    public Page<EmailOutboxResponse> listEmails(Pageable pageable) {
        UUID tenantId = requireTenantId();
        return emailOutboxRepository.findByTenantId(tenantId, pageable)
                .map(EmailOutboxResponse::from);
    }

    private String resolveIdempotencyKey(String headerKey, InvoiceIssuedEmailRequest request) {
        String raw = hasText(headerKey)
                ? headerKey.trim()
                : "invoice-issued:" + (request.invoiceId() != null ? request.invoiceId() : request.invoiceNumber().trim());
        if (raw.length() > 128) {
            throw new IllegalArgumentException("Idempotency-Key must not exceed 128 characters");
        }
        return raw;
    }

    private static String buildInvoiceIssuedHtml(
            String workspaceName,
            String invoiceNumber,
            String customerName,
            String currency,
            InvoiceIssuedEmailRequest request
    ) {
        StringBuilder html = new StringBuilder();
        html.append("<div style=\"font-family:sans-serif;max-width:560px;margin:auto;padding:24px;background:#faf8f4;color:#1c1917;\">")
                .append("<h2 style=\"margin:0 0 8px 0;\">Invoice ").append(HtmlUtils.htmlEscape(invoiceNumber)).append("</h2>")
                .append("<p>Hello ").append(HtmlUtils.htmlEscape(customerName)).append(",</p>")
                .append("<p>").append(HtmlUtils.htmlEscape(workspaceName))
                .append(" has issued invoice <strong>").append(HtmlUtils.htmlEscape(invoiceNumber)).append("</strong>.");

        if (request.totalAmount() != null) {
            String amountText = currency + " " + request.totalAmount().toPlainString();
            html.append(" Amount due: <strong>").append(HtmlUtils.htmlEscape(amountText)).append("</strong>.");
        }
        if (request.dueDate() != null) {
            html.append(" Due date: <strong>")
                    .append(HtmlUtils.htmlEscape(DateTimeFormatter.ISO_LOCAL_DATE.format(request.dueDate())))
                    .append("</strong>.");
        }
        html.append("</p>");
        if (hasText(request.notes())) {
            html.append("<p style=\"color:#78716c;font-size:13px;\">")
                    .append(HtmlUtils.htmlEscape(request.notes().trim()))
                    .append("</p>");
        }
        html.append("</div>");
        return html.toString();
    }

    private static String sanitizeHeaderValue(String raw) {
        return raw.replaceAll("[\\r\\n]+", " ").trim();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static UUID requireTenantId() {
        UUID tenantId = TenantContext.getTenantId();
        if (tenantId == null || NIL_TENANT.equals(tenantId)) {
            throw new IllegalStateException("TenantContext not set");
        }
        return tenantId;
    }
}
