package com.invox.notification.queue;

import com.invox.notification.entity.PdfJob;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Swappable durable queue port for asynchronous PDF invoice generation jobs.
 */
public interface PdfJobQueue {

    PdfJob enqueue(UUID tenantId, UUID invoiceId, long invoiceVersion, String snapshotJson, String requestedBySub);

    List<PdfJob> claimNextBatch(String workerId, int maxBatch, int maxPerTenant, Duration leaseDuration);

    int reclaimExpiredLeases(Instant now);

    void markReady(UUID jobId, String artifactKey, String etag, long sizeBytes);

    void markFailedOrDeadLetter(UUID jobId, String errorMessage, Instant now);
}
