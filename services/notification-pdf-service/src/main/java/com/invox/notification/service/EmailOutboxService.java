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

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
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
        String escapedWorkspace = HtmlUtils.htmlEscape(workspaceName);
        String escapedInvoice = HtmlUtils.htmlEscape(invoiceNumber);
        String escapedCustomer = HtmlUtils.htmlEscape(customerName);
        String escapedAmount = request.totalAmount() != null
                ? HtmlUtils.htmlEscape(currency + " " + formatMoney(request.totalAmount()))
                : "—";
        String escapedDue = request.dueDate() != null
                ? HtmlUtils.htmlEscape(DateTimeFormatter.ISO_LOCAL_DATE.format(request.dueDate()))
                : "Upon receipt";

        StringBuilder html = new StringBuilder();
        html.append("<!DOCTYPE html>")
                .append("<html lang=\"en\"><head><meta charset=\"UTF-8\"/>")
                .append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1.0\"/>")
                .append("<title>Invoice ").append(escapedInvoice).append("</title></head>")
                .append("<body style=\"margin:0;padding:0;background-color:#F7F5F0;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif;color:#141413;-webkit-font-smoothing:antialiased;\">")
                .append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"background-color:#F7F5F0;padding:36px 16px;\">")
                .append("<tr><td align=\"center\">")
                .append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"max-width:580px;background-color:#FFFFFF;border:1px solid #E6E1D7;border-radius:18px;overflow:hidden;box-shadow:0 16px 40px rgba(20,20,19,0.06);\">")
                // Obsidian Brand Header
                .append("<tr><td style=\"background-color:#0B0B0E;padding:26px 32px;border-bottom:2px solid #FF6B00;\">")
                .append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\"><tr>")
                .append("<td style=\"font-size:22px;font-weight:700;letter-spacing:-0.03em;color:#F5F4F0;\">Invox<span style=\"color:#FF6B00;\">.</span></td>")
                .append("<td align=\"right\"><span style=\"display:inline-block;padding:4px 10px;border-radius:999px;background-color:rgba(255,107,0,0.16);border:1px solid rgba(255,107,0,0.38);color:#FFB06B;font-size:10px;font-weight:600;letter-spacing:0.12em;\">INVOICE ISSUED</span></td>")
                .append("</tr></table></td></tr>")
                // Body Copy
                .append("<tr><td style=\"padding:34px 32px 28px 32px;\">")
                .append("<p style=\"margin:0 0 6px 0;font-size:12px;font-weight:600;letter-spacing:0.08em;text-transform:uppercase;color:#C84E06;\">").append(escapedWorkspace).append("</p>")
                .append("<h1 style=\"margin:0 0 14px 0;font-size:24px;line-height:1.25;font-weight:600;letter-spacing:-0.025em;color:#141413;\">Invoice ").append(escapedInvoice).append("</h1>")
                .append("<p style=\"margin:0 0 24px 0;font-size:15px;line-height:1.6;color:#4A4843;\">Hello ").append(escapedCustomer)
                .append(", a new invoice has been issued by <strong style=\"color:#141413;\">").append(escapedWorkspace).append("</strong>. Review the billing summary below.</p>")
                // Ledger Summary Card
                .append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"background-color:#0B0B0E;border-radius:14px;overflow:hidden;margin-bottom:24px;\">")
                .append("<tr><td style=\"padding:22px 24px;\">")
                .append("<div style=\"font-size:11px;font-weight:600;letter-spacing:0.09em;text-transform:uppercase;color:#A19D96;margin-bottom:6px;\">Amount Due</div>")
                .append("<div style=\"font-family:'SFMono-Regular',Consolas,'Liberation Mono',Menlo,monospace;font-size:28px;font-weight:600;letter-spacing:-0.02em;color:#F5F4F0;margin-bottom:16px;\">").append(escapedAmount).append("</div>")
                .append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"border-top:1px solid rgba(255,255,255,0.12);padding-top:14px;\"><tr>")
                .append("<td style=\"font-size:12px;color:#A19D96;\">Invoice Number<br/><span style=\"font-family:'SFMono-Regular',Consolas,monospace;font-size:13px;color:#F5F4F0;font-weight:500;\">").append(escapedInvoice).append("</span></td>")
                .append("<td align=\"right\" style=\"font-size:12px;color:#A19D96;\">Due Date<br/><span style=\"font-family:'SFMono-Regular',Consolas,monospace;font-size:13px;color:#FFB06B;font-weight:500;\">").append(escapedDue).append("</span></td>")
                .append("</tr></table>")
                .append("</td></tr></table>");

        if (hasText(request.notes())) {
            html.append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"background-color:#FBF9F5;border:1px solid #EAE5DC;border-left:3px solid #FF6B00;border-radius:8px;margin-bottom:22px;\">")
                    .append("<tr><td style=\"padding:14px 18px;\">")
                    .append("<div style=\"font-size:11px;font-weight:600;letter-spacing:0.08em;text-transform:uppercase;color:#78746D;margin-bottom:4px;\">Notes &amp; Payment Instructions</div>")
                    .append("<div style=\"font-size:13px;line-height:1.55;color:#4A4843;\">").append(HtmlUtils.htmlEscape(request.notes().trim())).append("</div>")
                    .append("</td></tr></table>");
        }

        html.append("<p style=\"margin:0;font-size:13px;line-height:1.55;color:#78746D;\">If you have any questions regarding this invoice, reply directly to <strong style=\"color:#3A3834;\">").append(escapedWorkspace).append("</strong>.</p>")
                .append("</td></tr>")
                // Footer
                .append("<tr><td style=\"padding:18px 32px;background-color:#FAF8F3;border-top:1px solid #EDE9E0;font-size:12px;color:#8A857D;\">")
                .append("Sent via Invox on behalf of ").append(escapedWorkspace).append(" &middot; B2B Invoicing Platform")
                .append("</td></tr>")
                .append("</table></td></tr></table></body></html>");
        return html.toString();
    }

    private static String formatMoney(BigDecimal amount) {
        DecimalFormat df = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.US));
        return df.format(amount);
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
