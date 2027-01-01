package com.invox.notification.dto;

import com.invox.notification.entity.EmailOutbox;
import com.invox.notification.entity.EmailStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Public email outbox status DTO. Intentionally omits {@code bodyHtml} and {@code invoiceSnapshotJson}
 * so API responses stay compact and avoid echoing raw rendered payloads.
 */
public record EmailOutboxResponse(
        UUID id,
        String idempotencyKey,
        UUID invoiceId,
        String recipientEmail,
        String subject,
        EmailStatus status,
        int attempts,
        int maxAttempts,
        String lastError,
        boolean hasAttachment,
        String attachmentFilename,
        Instant createdAt,
        Instant updatedAt
) {
    public static EmailOutboxResponse from(EmailOutbox email) {
        boolean hasAttachment = email.getInvoiceSnapshotJson() != null && !email.getInvoiceSnapshotJson().isBlank();
        return new EmailOutboxResponse(
                email.getId(),
                email.getIdempotencyKey(),
                email.getInvoiceId(),
                email.getRecipientEmail(),
                email.getSubject(),
                email.getStatus(),
                email.getAttempts(),
                email.getMaxAttempts(),
                email.getLastError(),
                hasAttachment,
                hasAttachment ? email.getAttachmentFilename() : null,
                email.getCreatedAt(),
                email.getUpdatedAt()
        );
    }
}
