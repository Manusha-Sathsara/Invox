package com.invox.notification.controller;

import com.invox.notification.dto.EmailOutboxResponse;
import com.invox.notification.dto.InvoiceIssuedEmailRequest;
import com.invox.notification.dto.PdfJobResponse;
import com.invox.notification.entity.EmailStatus;
import com.invox.notification.entity.PdfJob;
import com.invox.notification.entity.PdfJobStatus;
import com.invox.notification.service.EmailOutboxService;
import com.invox.notification.service.InvoiceReadClient;
import com.invox.notification.service.PdfJobService;
import com.invox.notification.storage.StoredPdf;
import com.invox.security.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class NotificationController {

    private static final CacheControl PRIVATE_PDF_CACHE = CacheControl.maxAge(Duration.ofSeconds(3600)).cachePrivate();

    private final PdfJobService pdfJobService;
    private final EmailOutboxService emailOutboxService;

    @PostMapping("/invoices/{invoiceId}/pdf/jobs")
    @PreAuthorize("hasAuthority('pdf:download')")
    public ResponseEntity<PdfJobResponse> enqueuePdfJob(
            @PathVariable UUID invoiceId,
            HttpServletRequest request
    ) {
        String apimAssertion = request.getHeader(InvoiceReadClient.HEADER_APIM_ASSERTION);
        String workspaceToken = request.getHeader(InvoiceReadClient.HEADER_WORKSPACE_TOKEN);
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);

        PdfJobResponse response = pdfJobService.enqueuePdfJob(invoiceId, apimAssertion, workspaceToken, correlationId);
        URI location = URI.create("/api/v1/invoices/" + invoiceId + "/pdf/jobs/" + response.jobId());

        if (response.status() == PdfJobStatus.READY) {
            ResponseEntity.BodyBuilder builder = ResponseEntity.ok().location(location);
            if (response.etag() != null && !response.etag().isBlank()) {
                builder.eTag(response.etag());
            }
            return builder.body(response);
        }
        return ResponseEntity.accepted().location(location).body(response);
    }

    @GetMapping("/invoices/{invoiceId}/pdf/jobs/{jobId}")
    @PreAuthorize("hasAuthority('pdf:download')")
    public ResponseEntity<PdfJobResponse> getPdfJob(
            @PathVariable UUID invoiceId,
            @PathVariable UUID jobId
    ) {
        return ResponseEntity.ok(pdfJobService.getJob(invoiceId, jobId));
    }

    @GetMapping(value = "/invoices/{invoiceId}/pdf/jobs/{jobId}/download")
    @PreAuthorize("hasAuthority('pdf:download')")
    public ResponseEntity<byte[]> downloadPdf(
            @PathVariable UUID invoiceId,
            @PathVariable UUID jobId,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch
    ) {
        PdfJob job = pdfJobService.getReadyJobForDownload(invoiceId, jobId);
        String etag = job.getEtag();

        if (matchesIfNoneMatch(ifNoneMatch, etag)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
                    .eTag(etag)
                    .cacheControl(PRIVATE_PDF_CACHE)
                    .build();
        }

        StoredPdf stored = pdfJobService.loadArtifact(job);
        String filename = pdfJobService.resolveDownloadFilename(job);
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(filename, StandardCharsets.UTF_8)
                .build();

        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .eTag(stored.etag())
                .cacheControl(PRIVATE_PDF_CACHE)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentLength(stored.content().length)
                .body(stored.content());
    }

    @GetMapping("/notifications/pdf-jobs/dlq")
    @PreAuthorize("hasAuthority('settings:manage')")
    public ResponseEntity<Page<PdfJobResponse>> listDeadLetterJobs(
            @PageableDefault(size = 20, sort = "updatedAt", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        return ResponseEntity.ok(pdfJobService.listDeadLetterJobs(pageable));
    }

    @PostMapping("/notifications/pdf-jobs/{jobId}/retry")
    @PreAuthorize("hasAuthority('settings:manage')")
    public ResponseEntity<PdfJobResponse> retryDeadLetterJob(@PathVariable UUID jobId) {
        return ResponseEntity.accepted().body(pdfJobService.retryDeadLetterJob(jobId));
    }

    @PostMapping("/notifications/emails/invoice-issued")
    @PreAuthorize("hasAuthority('invoices:issue')")
    public ResponseEntity<EmailOutboxResponse> enqueueInvoiceIssuedEmail(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody InvoiceIssuedEmailRequest request,
            HttpServletRequest httpRequest
    ) {
        String apimAssertion = httpRequest.getHeader(InvoiceReadClient.HEADER_APIM_ASSERTION);
        String workspaceToken = httpRequest.getHeader(InvoiceReadClient.HEADER_WORKSPACE_TOKEN);
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);

        EmailOutboxResponse response = emailOutboxService.enqueueInvoiceIssued(
                idempotencyKey,
                request,
                apimAssertion,
                workspaceToken,
                correlationId
        );
        HttpStatus status = response.status() == EmailStatus.SENT ? HttpStatus.OK : HttpStatus.ACCEPTED;
        return ResponseEntity.status(status).body(response);
    }

    @GetMapping("/notifications/emails")
    @PreAuthorize("hasAuthority('members:read')")
    public ResponseEntity<Page<EmailOutboxResponse>> listEmails(
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        return ResponseEntity.ok(emailOutboxService.listEmails(pageable));
    }

    static boolean matchesIfNoneMatch(String headerValue, String rawEtag) {
        if (headerValue == null || headerValue.isBlank() || rawEtag == null || rawEtag.isBlank()) {
            return false;
        }
        String target = unquoteEtag(rawEtag);
        for (String candidate : headerValue.split(",")) {
            String trimmed = candidate.trim();
            if ("*".equals(trimmed)) {
                return true;
            }
            if (unquoteEtag(trimmed).equals(target)) {
                return true;
            }
        }
        return false;
    }

    private static String unquoteEtag(String value) {
        String trimmed = value.trim();
        if (trimmed.startsWith("W/")) {
            trimmed = trimmed.substring(2).trim();
        }
        if (trimmed.length() >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            return trimmed.substring(1, trimmed.length() - 1);
        }
        return trimmed;
    }
}
