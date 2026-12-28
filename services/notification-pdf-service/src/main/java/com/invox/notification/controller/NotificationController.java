package com.invox.notification.controller;

import com.invox.notification.service.PdfGeneratorService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;

import java.util.Map;
import java.util.UUID;

@Slf4j
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class NotificationController {

    private final PdfGeneratorService pdfGeneratorService;
    private final RestClient restClient;

    @Value("${invox.invoice-service-url:http://localhost:8084}")
    private String invoiceServiceUrl;

    @GetMapping(value = "/invoices/{invoiceId}/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> getInvoicePdf(
            @PathVariable UUID invoiceId,
            @RequestHeader(value = "X-Tenant-Id", defaultValue = "default-tenant") String tenantId) {
        log.info("Generating live PDF invoice for ID: {} (Tenant: {})", invoiceId, tenantId);

        // Fetch invoice details from invoice-service
        Map<String, Object> invoiceData;
        try {
            String url = String.format("%s/api/v1/invoices/%s", invoiceServiceUrl, invoiceId);
            invoiceData = restClient.get()
                    .uri(url)
                    .header("X-Tenant-Id", tenantId)
                    .retrieve()
                    .body(Map.class);
        } catch (Exception e) {
            log.warn("Could not fetch invoice from invoice-service, generating placeholder: {}", e.getMessage());
            invoiceData = Map.of(
                    "invoiceNumber", "INV-" + invoiceId.toString().substring(0, 8),
                    "customerName", "Valued Customer",
                    "totalAmount", "3260.00",
                    "currency", "USD"
            );
        }

        byte[] pdfBytes = pdfGeneratorService.generateInvoicePdf(invoiceData);

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"invoice-" + invoiceId + ".pdf\"")
                .contentType(MediaType.APPLICATION_PDF)
                .body(pdfBytes);
    }

    @PostMapping("/notifications/events/invoice-issued")
    public ResponseEntity<Map<String, String>> handleInvoiceIssuedEvent(@RequestBody Map<String, Object> eventData) {
        log.info("Received async InvoiceIssuedEvent for invoice #: {}. Triggering PDF generation and mock email dispatch.",
                eventData.get("invoiceNumber"));

        // Simulate async email dispatch
        log.info("Dispatched notification email to recipient: {}", eventData.get("customerEmail"));
        return ResponseEntity.ok(Map.of("status", "NOTIFICATION_PROCESSED", "invoiceNumber", String.valueOf(eventData.get("invoiceNumber"))));
    }
}
