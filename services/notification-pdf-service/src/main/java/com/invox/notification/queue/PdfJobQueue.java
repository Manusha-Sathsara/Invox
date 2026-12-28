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

    PdfJob resetReadyToPending(UUID jobId, UUID tenantId, String snapshotJson);

    List<PdfJob> claimNextBatch(String workerId, int maxBatch, int maxPerTenant, Duration leaseDuration);

    int reclaimExpiredLeases(Instant now);

    boolean markReady(UUID jobId, String workerId, String artifactKey, String etag, long sizeBytes);

    boolean markFailedOrDeadLetter(UUID jobId, String workerId, String errorMessage, Instant now);
}
