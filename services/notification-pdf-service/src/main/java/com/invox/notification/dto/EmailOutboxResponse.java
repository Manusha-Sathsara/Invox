package com.invox.notification.dto;

import com.invox.notification.entity.EmailOutbox;
import com.invox.notification.entity.EmailStatus;

import java.time.Instant;
import java.util.UUID;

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
        Instant createdAt,
        Instant updatedAt
) {
    public static EmailOutboxResponse from(EmailOutbox email) {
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
                email.getCreatedAt(),
                email.getUpdatedAt()
        );
    }
}
