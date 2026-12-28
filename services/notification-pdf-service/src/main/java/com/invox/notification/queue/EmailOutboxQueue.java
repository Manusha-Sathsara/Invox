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

    EmailOutbox enqueue(
            UUID tenantId,
            String idempotencyKey,
            String recipientEmail,
            String subject,
            String bodyHtml,
            UUID invoiceId
    );

    List<EmailOutbox> claimNextBatch(String workerId, int maxBatch, int maxPerTenant, Duration leaseDuration);

    int reclaimExpiredLeases(Instant now);

    void markSent(UUID emailId);

    void markFailedOrDeadLetter(UUID emailId, String errorMessage, Instant now);
}
