package com.invox.notification.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.invox.notification.dto.EmailOutboxResponse;
import com.invox.notification.dto.InvoiceIssuedEmailRequest;
import com.invox.notification.dto.InvoiceItemSnapshot;
import com.invox.notification.dto.InvoiceSnapshot;
import com.invox.notification.entity.EmailOutbox;
import com.invox.notification.exception.ConflictException;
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
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class EmailOutboxService {

    private static final UUID NIL_TENANT = new UUID(0L, 0L);

    private final EmailOutboxQueue emailOutboxQueue;
    private final EmailOutboxRepository emailOutboxRepository;
    private final InvoiceReadClient invoiceReadClient;
    private final TenantReadClient tenantReadClient;
    private final ObjectMapper objectMapper;

    public EmailOutboxResponse enqueueInvoiceIssued(
            String headerIdempotencyKey,
            InvoiceIssuedEmailRequest request,
            String apimAssertion,
            String workspaceToken,
            String correlationId
    ) {
        UUID tenantId = requireTenantId();
        if (request.invoiceId() == null) {
            throw new IllegalArgumentException("invoiceId is required");
        }

        // Unconditionally fetch authoritative invoice snapshot regardless of attachPdf to block client spoofing
        InvoiceSnapshot snapshot = invoiceReadClient.fetchInvoice(
                request.invoiceId(),
                tenantId,
                apimAssertion,
                workspaceToken,
                correlationId
        );

        String normalizedStatus = hasText(snapshot.getStatus())
                ? snapshot.getStatus().trim().toUpperCase(Locale.ROOT)
                : "DRAFT";
        if ("DRAFT".equals(normalizedStatus) || "VOID".equals(normalizedStatus)) {
            throw new ConflictException("Only issued invoices can be emailed to customers (current status: " + normalizedStatus + ")");
        }

        // Strict recipient lock: always validate against and dispatch to the authoritative invoice customer email
        String authoritativeEmail = hasText(snapshot.getCustomerEmail()) ? snapshot.getCustomerEmail().trim() : null;
        if (authoritativeEmail == null) {
            throw new IllegalArgumentException("Invoice has no customer email address on file");
        }
        if (hasText(request.customerEmail()) && !request.customerEmail().trim().equalsIgnoreCase(authoritativeEmail)) {
            throw new IllegalArgumentException("Recipient email must match the customer email on the invoice");
        }

        // Resolve authoritative business name from tenant-service with safe fallback
        String workspaceName = tenantReadClient.resolveWorkspaceName(apimAssertion, workspaceToken, correlationId)
                .orElseGet(() -> hasText(snapshot.getWorkspaceName())
                        ? snapshot.getWorkspaceName().trim()
                        : (hasText(request.workspaceName()) ? request.workspaceName().trim() : "Invox"));
        snapshot.setWorkspaceName(workspaceName);

        String invoiceNumber = hasText(snapshot.getInvoiceNumber())
                ? snapshot.getInvoiceNumber().trim()
                : "INV-" + request.invoiceId().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        String idempotencyKey = resolveIdempotencyKey(headerIdempotencyKey, request.invoiceId(), invoiceNumber);

        boolean attachPdf = !Boolean.FALSE.equals(request.attachPdf());
        String attachmentFilename = attachPdf ? buildSafePdfFilename(invoiceNumber, request.invoiceId()) : null;
        String snapshotJson = attachPdf ? serializeSnapshot(snapshot) : null;

        String subject = buildSubject(normalizedStatus, invoiceNumber, workspaceName);
        String bodyHtml = buildStyledInvoiceHtml(snapshot, normalizedStatus, workspaceName, invoiceNumber, attachmentFilename);

        EmailOutbox email = emailOutboxQueue.enqueue(
                tenantId,
                idempotencyKey,
                authoritativeEmail,
                subject,
                bodyHtml,
                request.invoiceId(),
                snapshotJson,
                attachmentFilename
        );
        return EmailOutboxResponse.from(email);
    }

    @Transactional(readOnly = true)
    public Page<EmailOutboxResponse> listEmails(Pageable pageable) {
        UUID tenantId = requireTenantId();
        return emailOutboxRepository.findByTenantId(tenantId, pageable)
                .map(EmailOutboxResponse::from);
    }

    private String resolveIdempotencyKey(String headerKey, UUID invoiceId, String invoiceNumber) {
        String raw = hasText(headerKey)
                ? headerKey.trim()
                : "invoice-issued:" + (invoiceId != null ? invoiceId : invoiceNumber);
        if (raw.length() > 128) {
            throw new IllegalArgumentException("Idempotency-Key must not exceed 128 characters");
        }
        return raw;
    }

    static String buildSafePdfFilename(String invoiceNumber, UUID invoiceId) {
        String base = hasText(invoiceNumber)
                ? invoiceNumber
                        .replace("..", "-")
                        .replaceAll("[^A-Za-z0-9._-]", "-")
                        .replaceAll("-+", "-")
                        .replaceAll("^[.-]+|[.-]+$", "")
                : "";
        if (base.isBlank()) {
            base = "invoice-" + (invoiceId != null ? invoiceId.toString() : "document");
        }
        int maxBaseLen = 128 - 4;
        if (base.length() > maxBaseLen) {
            base = base.substring(0, maxBaseLen);
        }
        return base + ".pdf";
    }

    private static String buildSubject(String status, String invoiceNumber, String workspaceName) {
        String cleanInv = sanitizeHeaderValue(invoiceNumber);
        String cleanWs = sanitizeHeaderValue(workspaceName);
        return switch (status) {
            case "PARTIAL" -> "Invoice " + cleanInv + " (Partial Balance) from " + cleanWs;
            case "OVERDUE" -> "Overdue Invoice " + cleanInv + " from " + cleanWs;
            case "PAID" -> "Payment Receipt — Invoice " + cleanInv + " from " + cleanWs;
            default -> "Invoice " + cleanInv + " from " + cleanWs;
        };
    }

    private static String badgeLabelForStatus(String status) {
        return switch (status) {
            case "PARTIAL" -> "INVOICE &middot; PARTIAL";
            case "OVERDUE" -> "INVOICE &middot; OVERDUE";
            case "PAID" -> "INVOICE &middot; PAID";
            default -> "INVOICE ISSUED";
        };
    }

    private static String introSentenceForStatus(String status, String escapedWorkspace) {
        return switch (status) {
            case "PAID" -> "thank you for your payment to <strong style=\"color:#141413;\">" + escapedWorkspace + "</strong>. Here is your paid invoice receipt.";
            case "OVERDUE" -> "this invoice from <strong style=\"color:#141413;\">" + escapedWorkspace + "</strong> is currently past due. Please review the balance below.";
            case "PARTIAL" -> "a partial payment has been recorded on your invoice from <strong style=\"color:#141413;\">" + escapedWorkspace + "</strong>. Review the remaining balance below.";
            default -> "a new invoice has been issued by <strong style=\"color:#141413;\">" + escapedWorkspace + "</strong>. Review the itemized summary below.";
        };
    }

    /**
     * Pure table-based, inline-styled Invox HTML invoice template (Gmail Web/Mobile & Outlook safe —
     * zero CSS variables, zero Flexbox, zero CSS Grid, full HTML escaping on all untrusted values).
     */
    private static String buildStyledInvoiceHtml(
            InvoiceSnapshot snapshot,
            String status,
            String workspaceName,
            String invoiceNumber,
            String attachmentFilename
    ) {
        String currency = hasText(snapshot.getCurrency())
                ? snapshot.getCurrency().trim().toUpperCase(Locale.ROOT)
                : "USD";
        String customerName = hasText(snapshot.getCustomerName()) ? snapshot.getCustomerName().trim() : "Customer";

        String escapedWorkspace = HtmlUtils.htmlEscape(workspaceName);
        String escapedInvoice = HtmlUtils.htmlEscape(invoiceNumber);
        String escapedCustomer = HtmlUtils.htmlEscape(customerName);
        String escapedCustomerEmail = hasText(snapshot.getCustomerEmail())
                ? HtmlUtils.htmlEscape(snapshot.getCustomerEmail().trim())
                : "";
        String escapedCustomerAddress = hasText(snapshot.getCustomerAddress())
                ? HtmlUtils.htmlEscape(snapshot.getCustomerAddress().trim()).replace("\n", "<br/>")
                : "";
        String escapedCurrency = HtmlUtils.htmlEscape(currency);
        String escapedIssueDate = formatDate(snapshot.getIssueDate());
        String escapedDueDate = snapshot.getDueDate() != null ? formatDate(snapshot.getDueDate()) : "Upon receipt";

        BigDecimal subtotal = nz(snapshot.getSubtotal());
        BigDecimal discount = nz(snapshot.getDiscountAmount());
        BigDecimal taxTotal = nz(snapshot.getTaxTotal());
        BigDecimal total = nz(snapshot.getTotalAmount());
        BigDecimal amountPaid = nz(snapshot.getAmountPaid());
        BigDecimal balanceDue = snapshot.getBalanceDue() != null
                ? snapshot.getBalanceDue()
                : total.subtract(amountPaid).max(BigDecimal.ZERO);

        List<InvoiceItemSnapshot> items = snapshot.getItems() == null
                ? List.of()
                : snapshot.getItems().stream()
                .filter(Objects::nonNull)
                .sorted(Comparator.comparingInt(InvoiceItemSnapshot::getSortOrder))
                .toList();

        StringBuilder html = new StringBuilder(4096);
        html.append("<!DOCTYPE html>")
                .append("<html lang=\"en\"><head><meta charset=\"UTF-8\"/>")
                .append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1.0\"/>")
                .append("<title>Invoice ").append(escapedInvoice).append("</title></head>")
                .append("<body style=\"margin:0;padding:0;background-color:#F7F5F0;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif;color:#141413;-webkit-font-smoothing:antialiased;\">")
                .append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"background-color:#F7F5F0;padding:32px 14px;\">")
                .append("<tr><td align=\"center\">")
                .append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"max-width:620px;background-color:#FFFFFF;border:1px solid #E6E1D7;border-radius:16px;overflow:hidden;\">")
                // Obsidian Brand Header
                .append("<tr><td style=\"background-color:#0B0B0E;padding:24px 30px;border-bottom:3px solid #FF6B00;\">")
                .append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\"><tr>")
                .append("<td valign=\"middle\">")
                .append("<div style=\"font-size:21px;font-weight:700;letter-spacing:-0.03em;color:#F5F4F0;line-height:1.1;\">Invox<span style=\"color:#FF6B00;\">.</span></div>")
                .append("<div style=\"font-size:11px;color:#A19D96;margin-top:3px;\">").append(escapedWorkspace).append("</div>")
                .append("</td>")
                .append("<td align=\"right\" valign=\"middle\">")
                .append("<span style=\"display:inline-block;padding:5px 11px;border-radius:999px;background-color:#26160B;border:1px solid #8A3B08;color:#FFB06B;font-size:10px;font-weight:700;letter-spacing:0.11em;\">")
                .append(badgeLabelForStatus(status))
                .append("</span></td>")
                .append("</tr></table></td></tr>")
                // Main Content
                .append("<tr><td style=\"padding:30px 30px 26px 30px;\">")
                .append("<h1 style=\"margin:0 0 10px 0;font-size:24px;line-height:1.25;font-weight:600;letter-spacing:-0.025em;color:#141413;\">Invoice ")
                .append(escapedInvoice).append("</h1>")
                .append("<p style=\"margin:0 0 22px 0;font-size:14px;line-height:1.6;color:#4A4843;\">Hello ")
                .append(escapedCustomer).append(", ").append(introSentenceForStatus(status, escapedWorkspace)).append("</p>")
                // Bill To + Invoice Dates Band
                .append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"background-color:#FAF8F4;border:1px solid #E8E3D9;border-radius:10px;margin-bottom:22px;\">")
                .append("<tr>")
                .append("<td width=\"56%\" valign=\"top\" style=\"padding:16px 18px;border-right:1px solid #EAE5DC;\">")
                .append("<div style=\"font-size:10px;font-weight:700;letter-spacing:0.09em;text-transform:uppercase;color:#78746D;margin-bottom:5px;\">Bill To</div>")
                .append("<div style=\"font-size:14px;font-weight:600;color:#141413;\">").append(escapedCustomer).append("</div>");

        if (!escapedCustomerEmail.isEmpty()) {
            html.append("<div style=\"font-size:12px;color:#57534E;margin-top:2px;\">").append(escapedCustomerEmail).append("</div>");
        }
        if (!escapedCustomerAddress.isEmpty()) {
            html.append("<div style=\"font-size:12px;color:#78746D;margin-top:4px;line-height:1.45;\">").append(escapedCustomerAddress).append("</div>");
        }

        html.append("</td>")
                .append("<td width=\"44%\" valign=\"top\" style=\"padding:16px 18px;\">")
                .append("<div style=\"font-size:10px;font-weight:700;letter-spacing:0.09em;text-transform:uppercase;color:#78746D;margin-bottom:6px;\">Billing Details</div>")
                .append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"font-size:12px;line-height:1.7;\">")
                .append("<tr><td style=\"color:#78746D;\">Issued</td><td align=\"right\" style=\"font-family:'SFMono-Regular',Consolas,monospace;color:#141413;font-weight:500;\">").append(escapedIssueDate).append("</td></tr>")
                .append("<tr><td style=\"color:#78746D;\">Due</td><td align=\"right\" style=\"font-family:'SFMono-Regular',Consolas,monospace;color:#C84E06;font-weight:600;\">").append(escapedDueDate).append("</td></tr>")
                .append("<tr><td style=\"color:#78746D;\">Currency</td><td align=\"right\" style=\"font-family:'SFMono-Regular',Consolas,monospace;color:#141413;font-weight:500;\">").append(escapedCurrency).append("</td></tr>")
                .append("</table></td></tr></table>");

        // Line Items Table
        if (!items.isEmpty()) {
            html.append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"border:1px solid #E6E1D7;border-radius:10px;overflow:hidden;margin-bottom:22px;\">")
                    .append("<tr>")
                    .append("<th align=\"left\" style=\"background-color:#141418;color:#F5F4F0;font-size:11px;font-weight:600;padding:10px 12px;letter-spacing:0.04em;\">Description</th>")
                    .append("<th align=\"right\" style=\"background-color:#141418;color:#F5F4F0;font-size:11px;font-weight:600;padding:10px 10px;letter-spacing:0.04em;\">Qty</th>")
                    .append("<th align=\"right\" style=\"background-color:#141418;color:#F5F4F0;font-size:11px;font-weight:600;padding:10px 10px;letter-spacing:0.04em;\">Unit</th>")
                    .append("<th align=\"right\" style=\"background-color:#141418;color:#F5F4F0;font-size:11px;font-weight:600;padding:10px 10px;letter-spacing:0.04em;\">Tax</th>")
                    .append("<th align=\"right\" style=\"background-color:#141418;color:#F5F4F0;font-size:11px;font-weight:600;padding:10px 12px;letter-spacing:0.04em;\">Total</th>")
                    .append("</tr>");

            for (int i = 0; i < items.size(); i++) {
                InvoiceItemSnapshot item = items.get(i);
                String rowBg = (i % 2 == 1) ? "#FAF8F4" : "#FFFFFF";
                String desc = HtmlUtils.htmlEscape(hasText(item.getDescription()) ? item.getDescription().trim() : "Line item");
                String sku = hasText(item.getSku()) ? HtmlUtils.htmlEscape(item.getSku().trim()) : "";
                String qty = formatQuantity(item.getQuantity()) + (hasText(item.getUnit()) ? " " + HtmlUtils.htmlEscape(item.getUnit().trim()) : "");
                String unitPrice = HtmlUtils.htmlEscape(currency + " " + formatMoney(nz(item.getUnitPrice())));
                String taxPct = formatPercent(item.getTaxRate());
                String lineTotal = HtmlUtils.htmlEscape(currency + " " + formatMoney(computeLineTotal(item)));

                html.append("<tr>")
                        .append("<td style=\"background-color:").append(rowBg).append(";padding:10px 12px;border-top:1px solid #EDE8DE;font-size:13px;color:#141413;\">")
                        .append(desc);
                if (!sku.isEmpty()) {
                    html.append("<div style=\"font-size:11px;color:#78746D;margin-top:2px;font-family:'SFMono-Regular',Consolas,monospace;\">SKU: ").append(sku).append("</div>");
                }
                html.append("</td>")
                        .append("<td align=\"right\" style=\"background-color:").append(rowBg).append(";padding:10px 10px;border-top:1px solid #EDE8DE;font-family:'SFMono-Regular',Consolas,monospace;font-size:12px;color:#4A4843;white-space:nowrap;\">").append(qty).append("</td>")
                        .append("<td align=\"right\" style=\"background-color:").append(rowBg).append(";padding:10px 10px;border-top:1px solid #EDE8DE;font-family:'SFMono-Regular',Consolas,monospace;font-size:12px;color:#4A4843;white-space:nowrap;\">").append(unitPrice).append("</td>")
                        .append("<td align=\"right\" style=\"background-color:").append(rowBg).append(";padding:10px 10px;border-top:1px solid #EDE8DE;font-family:'SFMono-Regular',Consolas,monospace;font-size:12px;color:#78746D;white-space:nowrap;\">").append(taxPct).append("</td>")
                        .append("<td align=\"right\" style=\"background-color:").append(rowBg).append(";padding:10px 12px;border-top:1px solid #EDE8DE;font-family:'SFMono-Regular',Consolas,monospace;font-size:12px;font-weight:600;color:#141413;white-space:nowrap;\">").append(lineTotal).append("</td>")
                        .append("</tr>");
            }
            html.append("</table>");
        }

        // Obsidian Totals Ledger Card
        html.append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"background-color:#0B0B0E;border-radius:12px;margin-bottom:22px;\">")
                .append("<tr><td style=\"padding:20px 22px;\">")
                .append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"font-size:13px;\">")
                .append(summaryRow("Subtotal", currency + " " + formatMoney(subtotal), "#A19D96", "#F5F4F0", false));
        if (discount.compareTo(BigDecimal.ZERO) > 0) {
            html.append(summaryRow("Discount", "-" + currency + " " + formatMoney(discount), "#A19D96", "#F5F4F0", false));
        }
        html.append(summaryRow("Tax", currency + " " + formatMoney(taxTotal), "#A19D96", "#F5F4F0", false))
                .append(summaryRow("Total", currency + " " + formatMoney(total), "#D8D4CE", "#F5F4F0", true));
        if (amountPaid.compareTo(BigDecimal.ZERO) > 0) {
            html.append(summaryRow("Amount Paid", "-" + currency + " " + formatMoney(amountPaid), "#86EFAC", "#86EFAC", false));
        }
        html.append("<tr><td colspan=\"2\" style=\"padding-top:12px;border-top:1px solid #26262E;\"></td></tr>")
                .append("<tr>")
                .append("<td style=\"font-size:12px;font-weight:700;letter-spacing:0.08em;text-transform:uppercase;color:#FFB06B;\">")
                .append("PAID".equals(status) ? "Balance Due (Paid)" : "Balance Due")
                .append("</td>")
                .append("<td align=\"right\" style=\"font-family:'SFMono-Regular',Consolas,monospace;font-size:22px;font-weight:700;color:#FF6B00;\">")
                .append(HtmlUtils.htmlEscape(currency + " " + formatMoney(balanceDue)))
                .append("</td></tr></table></td></tr></table>");

        // Notes & Payment Instructions
        if (hasText(snapshot.getNotes())) {
            html.append(calloutBox("Notes", HtmlUtils.htmlEscape(snapshot.getNotes().trim()).replace("\n", "<br/>")));
        }
        if (hasText(snapshot.getPaymentInstructions())) {
            html.append(calloutBox("Payment Instructions", HtmlUtils.htmlEscape(snapshot.getPaymentInstructions().trim()).replace("\n", "<br/>")));
        }

        // Attachment Strip (only when PDF attachment is enabled)
        if (hasText(attachmentFilename)) {
            html.append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"background-color:#FFF5EC;border:1px solid #FFD8BA;border-radius:8px;margin-bottom:20px;\">")
                    .append("<tr><td style=\"padding:12px 16px;font-size:12px;color:#8A3B08;\">")
                    .append("<strong>PDF copy attached</strong> &middot; <span style=\"font-family:'SFMono-Regular',Consolas,monospace;\">")
                    .append(HtmlUtils.htmlEscape(attachmentFilename))
                    .append("</span></td></tr></table>");
        }

        html.append("<p style=\"margin:0;font-size:12px;line-height:1.55;color:#78746D;\">If you have any questions regarding this invoice, reply directly to <strong style=\"color:#3A3834;\">")
                .append(escapedWorkspace).append("</strong>.</p>")
                .append("</td></tr>")
                // Footer
                .append("<tr><td style=\"padding:16px 30px;background-color:#FAF8F3;border-top:1px solid #EDE9E0;font-size:12px;color:#8A857D;\">")
                .append("Sent via Invox on behalf of ").append(escapedWorkspace).append(" &middot; B2B Invoicing Platform")
                .append("</td></tr>")
                .append("</table></td></tr></table></body></html>");
        return html.toString();
    }

    private static String summaryRow(String label, String value, String labelColor, String valueColor, boolean bold) {
        String weight = bold ? "font-weight:700;" : "font-weight:400;";
        return "<tr>"
                + "<td style=\"padding:4px 0;color:" + labelColor + ";" + weight + "\">" + HtmlUtils.htmlEscape(label) + "</td>"
                + "<td align=\"right\" style=\"padding:4px 0;font-family:'SFMono-Regular',Consolas,monospace;color:" + valueColor + ";" + weight + "\">"
                + HtmlUtils.htmlEscape(value) + "</td></tr>";
    }

    private static String calloutBox(String heading, String escapedHtmlBody) {
        return "<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"background-color:#FBF9F5;border:1px solid #EAE5DC;border-left:3px solid #FF6B00;border-radius:8px;margin-bottom:16px;\">"
                + "<tr><td style=\"padding:13px 16px;\">"
                + "<div style=\"font-size:10px;font-weight:700;letter-spacing:0.08em;text-transform:uppercase;color:#78746D;margin-bottom:4px;\">" + HtmlUtils.htmlEscape(heading) + "</div>"
                + "<div style=\"font-size:13px;line-height:1.55;color:#4A4843;\">" + escapedHtmlBody + "</div>"
                + "</td></tr></table>";
    }

    private String serializeSnapshot(InvoiceSnapshot snapshot) {
        try {
            return objectMapper.writeValueAsString(snapshot);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize invoice snapshot for email outbox", ex);
        }
    }

    private static BigDecimal computeLineTotal(InvoiceItemSnapshot item) {
        if (item.getLineTotal() != null) {
            return item.getLineTotal();
        }
        BigDecimal sub = item.getLineSubtotal() != null
                ? item.getLineSubtotal()
                : nz(item.getQuantity()).multiply(nz(item.getUnitPrice()));
        BigDecimal tax = item.getLineTax() != null
                ? item.getLineTax()
                : sub.multiply(nz(item.getTaxRate())).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        return sub.add(tax).setScale(2, RoundingMode.HALF_UP);
    }

    private static String formatMoney(BigDecimal amount) {
        DecimalFormat df = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.US));
        return df.format(nz(amount).setScale(2, RoundingMode.HALF_UP));
    }

    private static String formatQuantity(BigDecimal qty) {
        if (qty == null) {
            return "0";
        }
        BigDecimal stripped = qty.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0, RoundingMode.UNNECESSARY).toPlainString() : stripped.toPlainString();
    }

    private static String formatPercent(BigDecimal rate) {
        if (rate == null) {
            return "0%";
        }
        BigDecimal stripped = rate.stripTrailingZeros();
        String text = stripped.scale() < 0
                ? stripped.setScale(0, RoundingMode.UNNECESSARY).toPlainString()
                : stripped.toPlainString();
        return text + "%";
    }

    private static String formatDate(LocalDate date) {
        return date == null ? "—" : DateTimeFormatter.ISO_LOCAL_DATE.format(date);
    }

    private static BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static String sanitizeHeaderValue(String raw) {
        return raw == null ? "" : raw.replaceAll("[\\r\\n]+", " ").trim();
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
