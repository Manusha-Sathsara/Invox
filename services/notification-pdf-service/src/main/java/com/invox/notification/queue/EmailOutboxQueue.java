package com.invox.notification.queue;

import com.invox.notification.entity.EmailOutbox;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Swappable durable queue port for asynchronous outbound email dispatch.
 */
public interface EmailOutboxQueue {

    default EmailOutbox enqueue(
            UUID tenantId,
            String idempotencyKey,
            String recipientEmail,
            String subject,
            String bodyHtml,
            UUID invoiceId
    ) {
        return enqueue(tenantId, idempotencyKey, recipientEmail, subject, bodyHtml, invoiceId, null, null);
    }

    EmailOutbox enqueue(
            UUID tenantId,
            String idempotencyKey,
            String recipientEmail,
            String subject,
            String bodyHtml,
            UUID invoiceId,
            String invoiceSnapshotJson,
            String attachmentFilename
    );

    List<EmailOutbox> claimNextBatch(String workerId, int maxBatch, int maxPerTenant, Duration leaseDuration);

    int reclaimExpiredLeases(Instant now);

    boolean markSent(UUID emailId, String workerId);

    boolean markFailedOrDeadLetter(UUID emailId, String workerId, String errorMessage, Instant now);
}
