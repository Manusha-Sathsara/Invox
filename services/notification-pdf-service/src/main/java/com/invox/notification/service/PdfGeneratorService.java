package com.invox.notification.service;

import com.lowagie.text.*;
import com.lowagie.text.pdf.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.Map;

@Slf4j
@Service
public class PdfGeneratorService {

    public byte[] generateInvoicePdf(Map<String, Object> invoiceData) {
        log.info("Generating PDF invoice for: {}", invoiceData.get("invoiceNumber"));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document document = new Document(PageSize.A4, 36, 36, 40, 40);

        try {
            PdfWriter.getInstance(document, out);
            document.open();

            // Colors
            Color primaryColor = new Color(99, 102, 241); // Indigo
            Color darkTextColor = new Color(15, 23, 42);
            Color mutedTextColor = new Color(100, 116, 139);

            // Fonts
            Font headerFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 22, primaryColor);
            Font titleFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 14, darkTextColor);
            Font regularFont = FontFactory.getFont(FontFactory.HELVETICA, 10, darkTextColor);
            Font mutedFont = FontFactory.getFont(FontFactory.HELVETICA, 9, mutedTextColor);
            Font tableHeaderFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 10, Color.WHITE);

            // Header Banner
            PdfPTable headerTable = new PdfPTable(2);
            headerTable.setWidthPercentage(100);
            headerTable.setWidths(new float[]{1, 1});

            PdfPCell logoCell = new PdfPCell(new Phrase("INVOX INVOICE", headerFont));
            logoCell.setBorder(Rectangle.NO_BORDER);
            headerTable.addCell(logoCell);

            PdfPCell invoiceMetaCell = new PdfPCell();
            invoiceMetaCell.setBorder(Rectangle.NO_BORDER);
            invoiceMetaCell.setHorizontalAlignment(Element.ALIGN_RIGHT);
            invoiceMetaCell.addElement(new Paragraph("Invoice #: " + invoiceData.getOrDefault("invoiceNumber", "N/A"), titleFont));
            invoiceMetaCell.addElement(new Paragraph("Issue Date: " + invoiceData.getOrDefault("issueDate", "N/A"), mutedFont));
            invoiceMetaCell.addElement(new Paragraph("Due Date: " + invoiceData.getOrDefault("dueDate", "N/A"), mutedFont));
            invoiceMetaCell.addElement(new Paragraph("Status: " + invoiceData.getOrDefault("status", "ISSUED"), titleFont));
            headerTable.addCell(invoiceMetaCell);

            document.add(headerTable);
            document.add(new Paragraph(" "));

            // Billed To Section
            PdfPTable billTable = new PdfPTable(2);
            billTable.setWidthPercentage(100);
            billTable.setWidths(new float[]{1, 1});

            PdfPCell billedTo = new PdfPCell();
            billedTo.setBorder(Rectangle.NO_BORDER);
            billedTo.addElement(new Paragraph("BILLED TO:", mutedFont));
            billedTo.addElement(new Paragraph(String.valueOf(invoiceData.getOrDefault("customerName", "Valued Customer")), titleFont));
            billedTo.addElement(new Paragraph(String.valueOf(invoiceData.getOrDefault("customerEmail", "")), regularFont));
            billedTo.addElement(new Paragraph(String.valueOf(invoiceData.getOrDefault("customerBillingAddress", "")), regularFont));
            billTable.addCell(billedTo);

            PdfPCell paymentTerms = new PdfPCell();
            paymentTerms.setBorder(Rectangle.NO_BORDER);
            paymentTerms.setHorizontalAlignment(Element.ALIGN_RIGHT);
            paymentTerms.addElement(new Paragraph("PAYMENT TERMS:", mutedFont));
            paymentTerms.addElement(new Paragraph("Currency: " + invoiceData.getOrDefault("currency", "USD"), regularFont));
            paymentTerms.addElement(new Paragraph("Net 30 Days", regularFont));
            billTable.addCell(paymentTerms);

            document.add(billTable);
            document.add(new Paragraph(" "));

            // Line Items Table
            PdfPTable itemsTable = new PdfPTable(5);
            itemsTable.setWidthPercentage(100);
            itemsTable.setWidths(new float[]{3.5f, 1f, 1.5f, 1f, 1.5f});

            String[] headers = {"Description", "Qty", "Unit Price", "Tax", "Total"};
            for (String h : headers) {
                PdfPCell cell = new PdfPCell(new Phrase(h, tableHeaderFont));
                cell.setBackgroundColor(primaryColor);
                cell.setPadding(6);
                itemsTable.addCell(cell);
            }

            // Summary Totals
            PdfPCell subtotalLabel = new PdfPCell(new Phrase("Subtotal:", tableHeaderFont));
            subtotalLabel.setColspan(4);
            subtotalLabel.setHorizontalAlignment(Element.ALIGN_RIGHT);
            subtotalLabel.setBackgroundColor(new Color(241, 245, 249));

            PdfPCell subtotalValue = new PdfPCell(new Phrase("$" + invoiceData.getOrDefault("subtotal", "0.00"), regularFont));
            subtotalValue.setBackgroundColor(new Color(241, 245, 249));

            PdfPCell totalLabel = new PdfPCell(new Phrase("TOTAL AMOUNT:", titleFont));
            totalLabel.setColspan(4);
            totalLabel.setHorizontalAlignment(Element.ALIGN_RIGHT);
            totalLabel.setBackgroundColor(new Color(224, 231, 255));

            PdfPCell totalValue = new PdfPCell(new Phrase("$" + invoiceData.getOrDefault("totalAmount", "0.00"), titleFont));
            totalValue.setBackgroundColor(new Color(224, 231, 255));

            itemsTable.addCell(subtotalLabel);
            itemsTable.addCell(subtotalValue);
            itemsTable.addCell(totalLabel);
            itemsTable.addCell(totalValue);

            document.add(itemsTable);
            document.add(new Paragraph(" "));

            // Footer / Notes
            Paragraph notes = new Paragraph("Notes: " + invoiceData.getOrDefault("notes", "Thank you for choosing INVOX!"), mutedFont);
            document.add(notes);

            document.close();
            return out.toByteArray();
        } catch (Exception e) {
            log.error("Failed to generate PDF for invoice: {}", e.getMessage(), e);
            throw new RuntimeException("PDF generation failed: " + e.getMessage(), e);
        }
    }
}
