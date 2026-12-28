package com.invox.notification.service;

import com.invox.notification.dto.InvoiceItemSnapshot;
import com.invox.notification.dto.InvoiceSnapshot;
import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.FontFactory;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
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

/**
 * OpenPDF 2.0.3 renderer producing corporate B2B invoices styled in ivory, carbon, and amber.
 * Renders header metadata, Bill-To block, all invoice line items, financial summary, and footer.
 */
@Slf4j
@Service
public class PdfGeneratorService {

    // Ivory / Carbon / Amber palette
    private static final Color CARBON = new Color(28, 25, 23);           // #1C1917
    private static final Color CARBON_SOFT = new Color(41, 37, 36);      // #292524
    private static final Color IVORY = new Color(250, 248, 244);         // #FAF8F4
    private static final Color IVORY_ALT = new Color(244, 240, 232);     // #F4F0E8
    private static final Color STONE_BORDER = new Color(231, 226, 216);  // #E7E2D8
    private static final Color MUTED_TEXT = new Color(120, 113, 108);    // #78716C
    private static final Color AMBER = new Color(217, 119, 6);           // #D97706
    private static final Color AMBER_BG = new Color(254, 243, 199);      // #FEF3C7
    private static final Color AMBER_TEXT = new Color(146, 64, 14);      // #92400E

    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ISO_LOCAL_DATE;

    public byte[] generateInvoicePdf(InvoiceSnapshot invoice) {
        if (invoice == null) {
            throw new IllegalArgumentException("Invoice snapshot must not be null");
        }
        String invoiceNumber = safeOrDefault(invoice.getInvoiceNumber(), "DRAFT");
        String currency = normalizeCurrency(invoice.getCurrency());
        String workspaceName = safeOrDefault(invoice.getWorkspaceName(), "Invox");
        String statusLabel = safeOrDefault(invoice.getStatus(), "DRAFT").replace('_', ' ');

        log.debug("Rendering PDF for invoiceNumber={} version={}", invoiceNumber, invoice.getVersion());

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document document = new Document(PageSize.A4, 36, 36, 32, 36);

        try {
            PdfWriter.getInstance(document, out);
            document.addTitle("Invoice " + invoiceNumber);
            document.addAuthor(workspaceName);
            document.addSubject("B2B Invoice " + invoiceNumber);
            document.addCreator("Invox Notification & PDF Service");
            document.open();

            Font brandFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 20, CARBON);
            Font brandTagFont = FontFactory.getFont(FontFactory.HELVETICA, 8, MUTED_TEXT);
            Font titleFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 22, AMBER);
            Font sectionLabelFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8, MUTED_TEXT);
            Font strongFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 10, CARBON);
            Font regularFont = FontFactory.getFont(FontFactory.HELVETICA, 9.5f, CARBON_SOFT);
            Font mutedFont = FontFactory.getFont(FontFactory.HELVETICA, 8.5f, MUTED_TEXT);
            Font badgeFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8.5f, AMBER_TEXT);
            Font tableHeaderFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8.5f, Color.WHITE);
            Font totalLabelFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 10.5f, CARBON);
            Font totalValueFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 10.5f, AMBER_TEXT);

            // Top amber accent bar
            addAccentRule(document, AMBER, 3.5f);

            // Header section
            PdfPTable header = new PdfPTable(2);
            header.setWidthPercentage(100);
            header.setWidths(new float[]{1.2f, 1.0f});
            header.setSpacingBefore(14);
            header.setSpacingAfter(18);

            PdfPCell brandCell = new PdfPCell();
            brandCell.setBorder(Rectangle.NO_BORDER);
            brandCell.setVerticalAlignment(Element.ALIGN_TOP);
            brandCell.setPadding(0);
            Paragraph brandTitle = new Paragraph(workspaceName, brandFont);
            brandTitle.setSpacingAfter(2);
            brandCell.addElement(brandTitle);
            brandCell.addElement(new Paragraph("INVOX BILLING & INVOICING", brandTagFont));
            header.addCell(brandCell);

            PdfPCell metaCell = new PdfPCell();
            metaCell.setBorder(Rectangle.NO_BORDER);
            metaCell.setHorizontalAlignment(Element.ALIGN_RIGHT);
            metaCell.setVerticalAlignment(Element.ALIGN_TOP);
            metaCell.setPadding(0);

            Paragraph invTitle = new Paragraph("INVOICE", titleFont);
            invTitle.setAlignment(Element.ALIGN_RIGHT);
            invTitle.setSpacingAfter(4);
            metaCell.addElement(invTitle);

            Paragraph invNumber = new Paragraph(invoiceNumber, strongFont);
            invNumber.setAlignment(Element.ALIGN_RIGHT);
            invNumber.setSpacingAfter(6);
            metaCell.addElement(invNumber);

            // Status badge
            PdfPTable badgeWrapper = new PdfPTable(1);
            badgeWrapper.setTotalWidth(110);
            badgeWrapper.setHorizontalAlignment(Element.ALIGN_RIGHT);
            badgeWrapper.setWidthPercentage(42);
            PdfPCell badgeCell = new PdfPCell(new Phrase(statusLabel, badgeFont));
            badgeCell.setBackgroundColor(AMBER_BG);
            badgeCell.setBorderColor(AMBER);
            badgeCell.setBorderWidth(0.75f);
            badgeCell.setHorizontalAlignment(Element.ALIGN_CENTER);
            badgeCell.setPaddingTop(3);
            badgeCell.setPaddingBottom(4);
            badgeCell.setPaddingLeft(8);
            badgeCell.setPaddingRight(8);
            badgeWrapper.addCell(badgeCell);
            metaCell.addElement(badgeWrapper);

            Paragraph issueMeta = new Paragraph("Issue Date: " + formatDate(invoice.getIssueDate()), mutedFont);
            issueMeta.setAlignment(Element.ALIGN_RIGHT);
            issueMeta.setSpacingBefore(6);
            metaCell.addElement(issueMeta);

            Paragraph dueMeta = new Paragraph("Due Date: " + formatDate(invoice.getDueDate()), mutedFont);
            dueMeta.setAlignment(Element.ALIGN_RIGHT);
            metaCell.addElement(dueMeta);

            header.addCell(metaCell);
            document.add(header);

            // Bill-To + Details band
            PdfPTable parties = new PdfPTable(2);
            parties.setWidthPercentage(100);
            parties.setWidths(new float[]{1.45f, 1.0f});
            parties.setSpacingAfter(20);

            PdfPCell billToCell = new PdfPCell();
            billToCell.setBackgroundColor(IVORY);
            billToCell.setBorderColor(STONE_BORDER);
            billToCell.setBorderWidth(0.5f);
            billToCell.setBorderColorLeft(AMBER);
            billToCell.setBorderWidthLeft(3f);
            billToCell.setPadding(12);

            Paragraph billLabel = new Paragraph("BILL TO", sectionLabelFont);
            billLabel.setSpacingAfter(4);
            billToCell.addElement(billLabel);

            billToCell.addElement(new Paragraph(safeOrDefault(invoice.getCustomerName(), "Customer"), strongFont));
            String customerEmail = sanitizeText(invoice.getCustomerEmail());
            if (!customerEmail.isEmpty()) {
                Paragraph emailPara = new Paragraph(customerEmail, regularFont);
                emailPara.setSpacingBefore(2);
                billToCell.addElement(emailPara);
            }
            String customerAddress = sanitizeMultiline(invoice.getCustomerAddress());
            if (!customerAddress.isEmpty()) {
                Paragraph addrPara = new Paragraph(customerAddress, mutedFont);
                addrPara.setSpacingBefore(3);
                billToCell.addElement(addrPara);
            }
            parties.addCell(billToCell);

            PdfPCell detailsCell = new PdfPCell();
            detailsCell.setBackgroundColor(IVORY);
            detailsCell.setBorderColor(STONE_BORDER);
            detailsCell.setBorderWidth(0.5f);
            detailsCell.setPadding(12);
            detailsCell.setVerticalAlignment(Element.ALIGN_TOP);

            Paragraph detailsLabel = new Paragraph("INVOICE DETAILS", sectionLabelFont);
            detailsLabel.setSpacingAfter(4);
            detailsCell.addElement(detailsLabel);

            PdfPTable detailRows = new PdfPTable(2);
            detailRows.setWidthPercentage(100);
            detailRows.setWidths(new float[]{1.0f, 1.2f});
            addDetailRow(detailRows, "Invoice #", invoiceNumber, mutedFont, regularFont);
            addDetailRow(detailRows, "Currency", currency, mutedFont, regularFont);
            addDetailRow(detailRows, "Issue Date", formatDate(invoice.getIssueDate()), mutedFont, regularFont);
            addDetailRow(detailRows, "Due Date", formatDate(invoice.getDueDate()), mutedFont, regularFont);
            detailsCell.addElement(detailRows);
            parties.addCell(detailsCell);

            document.add(parties);

            // Line items table (5 columns)
            PdfPTable itemsTable = new PdfPTable(5);
            itemsTable.setWidthPercentage(100);
            itemsTable.setWidths(new float[]{3.8f, 0.9f, 1.4f, 0.9f, 1.5f});
            itemsTable.setHeaderRows(1);
            itemsTable.setSplitLate(false);
            itemsTable.setSpacingAfter(14);

            addTableHeader(itemsTable, "Description", Element.ALIGN_LEFT, tableHeaderFont);
            addTableHeader(itemsTable, "Qty", Element.ALIGN_RIGHT, tableHeaderFont);
            addTableHeader(itemsTable, "Unit Price", Element.ALIGN_RIGHT, tableHeaderFont);
            addTableHeader(itemsTable, "Tax %", Element.ALIGN_RIGHT, tableHeaderFont);
            addTableHeader(itemsTable, "Line Total", Element.ALIGN_RIGHT, tableHeaderFont);

            List<InvoiceItemSnapshot> items = invoice.getItems() == null
                    ? List.of()
                    : invoice.getItems().stream()
                    .filter(Objects::nonNull)
                    .sorted(Comparator.comparingInt(InvoiceItemSnapshot::getSortOrder))
                    .toList();

            if (items.isEmpty()) {
                PdfPCell emptyCell = new PdfPCell(new Phrase("No line items recorded.", mutedFont));
                emptyCell.setColspan(5);
                emptyCell.setBackgroundColor(IVORY);
                emptyCell.setBorderColor(STONE_BORDER);
                emptyCell.setBorderWidth(0.5f);
                emptyCell.setHorizontalAlignment(Element.ALIGN_CENTER);
                emptyCell.setPadding(12);
                itemsTable.addCell(emptyCell);
            } else {
                for (int i = 0; i < items.size(); i++) {
                    InvoiceItemSnapshot item = items.get(i);
                    Color rowBg = (i % 2 == 1) ? IVORY_ALT : Color.WHITE;

                    String desc = safeOrDefault(item.getDescription(), "Item");
                    String sku = sanitizeText(item.getSku());
                    PdfPCell descCell = new PdfPCell();
                    descCell.setBackgroundColor(rowBg);
                    descCell.setBorderColor(STONE_BORDER);
                    descCell.setBorderWidth(0.5f);
                    descCell.setPadding(8);
                    descCell.addElement(new Phrase(desc, regularFont));
                    if (!sku.isEmpty()) {
                        Paragraph skuPara = new Paragraph("SKU: " + sku, mutedFont);
                        skuPara.setSpacingBefore(1);
                        descCell.addElement(skuPara);
                    }
                    itemsTable.addCell(descCell);

                    String qtyText = formatQuantity(item.getQuantity());
                    String unit = sanitizeText(item.getUnit());
                    if (!unit.isEmpty()) {
                        qtyText = qtyText + " " + unit;
                    }
                    itemsTable.addCell(lineCell(qtyText, Element.ALIGN_RIGHT, rowBg, regularFont));
                    itemsTable.addCell(lineCell(formatMoney(currency, item.getUnitPrice()), Element.ALIGN_RIGHT, rowBg, regularFont));
                    itemsTable.addCell(lineCell(formatPercent(item.getTaxRate()), Element.ALIGN_RIGHT, rowBg, regularFont));
                    itemsTable.addCell(lineCell(formatMoney(currency, computeLineTotal(item)), Element.ALIGN_RIGHT, rowBg, strongFont));
                }
            }
            document.add(itemsTable);

            // Summary block (right-aligned)
            PdfPTable summaryOuter = new PdfPTable(2);
            summaryOuter.setWidthPercentage(100);
            summaryOuter.setWidths(new float[]{1.15f, 1.0f});
            summaryOuter.setSpacingAfter(20);

            PdfPCell spacer = new PdfPCell(new Phrase(""));
            spacer.setBorder(Rectangle.NO_BORDER);
            summaryOuter.addCell(spacer);

            PdfPTable summary = new PdfPTable(2);
            summary.setWidthPercentage(100);
            summary.setWidths(new float[]{1.1f, 1.15f});

            BigDecimal subtotal = nz(invoice.getSubtotal());
            BigDecimal discount = nz(invoice.getDiscountAmount());
            BigDecimal taxTotal = nz(invoice.getTaxTotal());
            BigDecimal total = nz(invoice.getTotalAmount());
            BigDecimal amountPaid = nz(invoice.getAmountPaid());
            BigDecimal balanceDue = invoice.getBalanceDue() != null
                    ? invoice.getBalanceDue()
                    : total.subtract(amountPaid).max(BigDecimal.ZERO);

            addSummaryRow(summary, "Subtotal", formatMoney(currency, subtotal), regularFont, regularFont, Color.WHITE);
            if (discount.compareTo(BigDecimal.ZERO) > 0) {
                addSummaryRow(summary, "Discount", "-" + formatMoney(currency, discount), regularFont, regularFont, Color.WHITE);
            }
            addSummaryRow(summary, "Tax", formatMoney(currency, taxTotal), regularFont, regularFont, Color.WHITE);
            addSummaryRow(summary, "Total", formatMoney(currency, total), totalLabelFont, totalValueFont, IVORY);
            addSummaryRow(summary, "Amount Paid", formatMoney(currency, amountPaid), regularFont, regularFont, Color.WHITE);
            addSummaryRow(summary, "Balance Due", formatMoney(currency, balanceDue), strongFont, strongFont, AMBER_BG);

            PdfPCell summaryWrapper = new PdfPCell(summary);
            summaryWrapper.setBorderColor(STONE_BORDER);
            summaryWrapper.setBorderWidth(0.75f);
            summaryWrapper.setPadding(0);
            summaryOuter.addCell(summaryWrapper);

            document.add(summaryOuter);

            // Footer: Notes & Payment Instructions
            String notes = sanitizeMultiline(invoice.getNotes());
            String instructions = sanitizeMultiline(invoice.getPaymentInstructions());

            addAccentRule(document, STONE_BORDER, 0.75f);
            PdfPTable footer = new PdfPTable(2);
            footer.setWidthPercentage(100);
            footer.setWidths(new float[]{1.0f, 1.0f});
            footer.setSpacingBefore(10);

            PdfPCell notesCell = new PdfPCell();
            notesCell.setBorder(Rectangle.NO_BORDER);
            notesCell.setPaddingRight(12);
            notesCell.setPaddingLeft(0);
            if (!notes.isEmpty()) {
                Paragraph lbl = new Paragraph("NOTES", sectionLabelFont);
                lbl.setSpacingAfter(3);
                notesCell.addElement(lbl);
                notesCell.addElement(new Paragraph(notes, mutedFont));
            } else {
                notesCell.addElement(new Paragraph("Thank you for your business.", mutedFont));
            }
            footer.addCell(notesCell);

            PdfPCell payCell = new PdfPCell();
            payCell.setBorder(Rectangle.NO_BORDER);
            payCell.setPaddingLeft(12);
            payCell.setPaddingRight(0);
            if (!instructions.isEmpty()) {
                Paragraph lbl = new Paragraph("PAYMENT INSTRUCTIONS", sectionLabelFont);
                lbl.setSpacingAfter(3);
                payCell.addElement(lbl);
                payCell.addElement(new Paragraph(instructions, mutedFont));
            }
            footer.addCell(payCell);

            document.add(footer);
            document.close();
            return out.toByteArray();
        } catch (DocumentException ex) {
            log.error("OpenPDF rendering failed for invoiceNumber={}: {}", invoiceNumber, ex.getMessage(), ex);
            throw new IllegalStateException("PDF generation failed: " + ex.getMessage(), ex);
        }
    }

    private static void addAccentRule(Document document, Color color, float height) throws DocumentException {
        PdfPTable rule = new PdfPTable(1);
        rule.setWidthPercentage(100);
        PdfPCell cell = new PdfPCell(new Phrase(""));
        cell.setBackgroundColor(color);
        cell.setBorder(Rectangle.NO_BORDER);
        cell.setFixedHeight(height);
        rule.addCell(cell);
        document.add(rule);
    }

    private static void addDetailRow(PdfPTable table, String label, String value, Font labelFont, Font valueFont) {
        PdfPCell l = new PdfPCell(new Phrase(label, labelFont));
        l.setBorder(Rectangle.NO_BORDER);
        l.setPaddingTop(2);
        l.setPaddingBottom(2);
        l.setPaddingLeft(0);
        table.addCell(l);

        PdfPCell v = new PdfPCell(new Phrase(value, valueFont));
        v.setBorder(Rectangle.NO_BORDER);
        v.setHorizontalAlignment(Element.ALIGN_RIGHT);
        v.setPaddingTop(2);
        v.setPaddingBottom(2);
        v.setPaddingRight(0);
        table.addCell(v);
    }

    private static void addTableHeader(PdfPTable table, String title, int alignment, Font font) {
        PdfPCell cell = new PdfPCell(new Phrase(title, font));
        cell.setBackgroundColor(CARBON);
        cell.setBorderColor(CARBON);
        cell.setHorizontalAlignment(alignment);
        cell.setPaddingTop(7);
        cell.setPaddingBottom(7);
        cell.setPaddingLeft(8);
        cell.setPaddingRight(8);
        table.addCell(cell);
    }

    private static PdfPCell lineCell(String text, int alignment, Color bg, Font font) {
        PdfPCell cell = new PdfPCell(new Phrase(text, font));
        cell.setBackgroundColor(bg);
        cell.setBorderColor(STONE_BORDER);
        cell.setBorderWidth(0.5f);
        cell.setHorizontalAlignment(alignment);
        cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
        cell.setPadding(8);
        return cell;
    }

    private static void addSummaryRow(
            PdfPTable table,
            String label,
            String value,
            Font labelFont,
            Font valueFont,
            Color bg
    ) {
        PdfPCell l = new PdfPCell(new Phrase(label, labelFont));
        l.setBackgroundColor(bg);
        l.setBorder(Rectangle.BOTTOM);
        l.setBorderColor(STONE_BORDER);
        l.setBorderWidth(0.5f);
        l.setPaddingTop(6);
        l.setPaddingBottom(6);
        l.setPaddingLeft(10);
        table.addCell(l);

        PdfPCell v = new PdfPCell(new Phrase(value, valueFont));
        v.setBackgroundColor(bg);
        v.setBorder(Rectangle.BOTTOM);
        v.setBorderColor(STONE_BORDER);
        v.setBorderWidth(0.5f);
        v.setHorizontalAlignment(Element.ALIGN_RIGHT);
        v.setPaddingTop(6);
        v.setPaddingBottom(6);
        v.setPaddingRight(10);
        table.addCell(v);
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

    static String formatMoney(String currency, BigDecimal amount) {
        DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(Locale.US);
        DecimalFormat df = new DecimalFormat("#,##0.00", symbols);
        BigDecimal scaled = nz(amount).setScale(2, RoundingMode.HALF_UP);
        return currency + " " + df.format(scaled);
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
        return date == null ? "—" : DATE_FORMAT.format(date);
    }

    private static String normalizeCurrency(String raw) {
        String cleaned = sanitizeText(raw).toUpperCase(Locale.ROOT);
        return cleaned.isEmpty() ? "USD" : cleaned;
    }

    private static BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static String safeOrDefault(String value, String fallback) {
        String cleaned = sanitizeText(value);
        return cleaned.isEmpty() ? fallback : cleaned;
    }

    private static String sanitizeText(String raw) {
        if (raw == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\r' || c == '\n' || c == '\t') {
                sb.append(' ');
            } else if (c >= 0x20 && c != 0x7F) {
                sb.append(c);
            }
        }
        return sb.toString().trim();
    }

    private static String sanitizeMultiline(String raw) {
        if (raw == null) {
            return "";
        }
        String normalized = raw.replace("\r\n", "\n").replace('\r', '\n');
        StringBuilder sb = new StringBuilder(normalized.length());
        for (int i = 0; i < normalized.length(); i++) {
            char c = normalized.charAt(i);
            if (c == '\n') {
                sb.append('\n');
            } else if (c == '\t') {
                sb.append(' ');
            } else if (c >= 0x20 && c != 0x7F) {
                sb.append(c);
            }
        }
        return sb.toString().trim();
    }
}
