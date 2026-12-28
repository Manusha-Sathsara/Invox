package com.invox.notification.dto;

import com.invox.notification.entity.PdfJob;
import com.invox.notification.entity.PdfJobStatus;

import java.time.Instant;
import java.util.UUID;

public record PdfJobResponse(
        UUID jobId,
        PdfJobStatus status,
        UUID invoiceId,
        long invoiceVersion,
        String etag,
        Long sizeBytes,
        int attempts,
        int maxAttempts,
        String lastError,
        String downloadUrl,
        Instant createdAt,
        Instant updatedAt
) {
    public static PdfJobResponse from(PdfJob job) {
        return new PdfJobResponse(
                job.getId(),
                job.getStatus(),
                job.getInvoiceId(),
                job.getInvoiceVersion(),
                job.getEtag(),
                job.getSizeBytes(),
                job.getAttempts(),
                job.getMaxAttempts(),
                job.getLastError(),
                "/api/v1/invoices/" + job.getInvoiceId() + "/pdf/jobs/" + job.getId() + "/download",
                job.getCreatedAt(),
                job.getUpdatedAt()
        );
    }
}
