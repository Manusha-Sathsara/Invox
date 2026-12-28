package com.invox.payment.service;

import com.invox.payment.dto.PaymentRequest;
import com.invox.payment.dto.PaymentResponse;
import com.invox.payment.entity.Payment;
import com.invox.payment.entity.PaymentMethod;
import com.invox.payment.entity.PaymentStatus;
import com.invox.payment.exception.ConflictException;
import com.invox.payment.exception.UpstreamClientException;
import com.invox.payment.service.InvoicePaymentClient.SyncResult;
import com.invox.payment.service.PaymentPersistenceService.NewPaymentCommand;
import com.invox.security.TenantContext;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentService {

    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 128;

    private final PaymentPersistenceService persistenceService;
    private final InvoicePaymentClient invoicePaymentClient;

    public Page<PaymentResponse> getPayments(
            UUID invoiceId,
            PaymentStatus status,
            PaymentMethod method,
            LocalDate from,
            LocalDate to,
            Pageable pageable
    ) {
        if (from != null && to != null && to.isBefore(from)) {
            throw new IllegalArgumentException("'to' date must not be before 'from' date");
        }
        Specification<Payment> spec = buildSearchSpecification(invoiceId, status, method, from, to);
        return persistenceService.search(spec, pageable);
    }

    public List<PaymentResponse> getPaymentsForInvoice(UUID invoiceId) {
        return persistenceService.findByInvoiceId(invoiceId);
    }

    public PaymentResponse getPaymentById(UUID id) {
        return PaymentResponse.from(persistenceService.findByIdOrThrow(id));
    }

    public PaymentResult recordPayment(
            PaymentRequest request,
            String rawIdempotencyKey,
            String apimAssertion,
            String workspaceToken,
            String correlationId
    ) {
        String idempotencyKey = normalizeIdempotencyKey(rawIdempotencyKey);
        BigDecimal amount = normalizeAmount(request.getAmount());
        String reference = trimToNull(request.getReference());
        String notes = trimToNull(request.getNotes());
        String requestHash = hashRequest(
                request.getInvoiceId(),
                amount,
                request.getMethod(),
                reference,
                request.getPaymentDate(),
                notes
        );

        Payment existing = persistenceService.findByIdempotencyKey(idempotencyKey).orElse(null);
        if (existing != null) {
            if (!existing.getRequestHash().equals(requestHash)) {
                throw new ConflictException("Idempotency-Key has already been used with a different request payload");
            }
            if (existing.getStatus() == PaymentStatus.APPLIED) {
                log.debug("Replaying APPLIED payment id={} for idempotencyKey={}", existing.getId(), idempotencyKey);
                return new PaymentResult(PaymentResponse.from(existing), HttpStatus.OK, false);
            }
            if (existing.getStatus() == PaymentStatus.FAILED) {
                throw new ConflictException(
                        "Payment for this Idempotency-Key previously failed and cannot be retried; use a new Idempotency-Key"
                );
            }
            return syncExistingPending(existing, apimAssertion, workspaceToken, correlationId);
        }

        NewPaymentCommand cmd = new NewPaymentCommand(
                request.getInvoiceId(),
                idempotencyKey,
                requestHash,
                amount,
                request.getMethod(),
                reference,
                request.getPaymentDate(),
                notes,
                requireUserSub()
        );

        SyncResult syncResult = invoicePaymentClient.syncPayment(
                cmd.invoiceId(),
                cmd.amount(),
                cmd.method(),
                cmd.reference(),
                cmd.idempotencyKey(),
                apimAssertion,
                workspaceToken,
                correlationId
        );

        return switch (syncResult) {
            case SyncResult.Applied ignored -> persistNewApplied(cmd);
            case SyncResult.ClientRejected rejected ->
                    throw new UpstreamClientException(rejected.status(), rejected.problemDetail());
            case SyncResult.TransientFailure failure -> persistNewPending(cmd, failure.sanitizedError());
        };
    }

    public PaymentResult retrySync(
            UUID id,
            String apimAssertion,
            String workspaceToken,
            String correlationId
    ) {
        Payment existing = persistenceService.findByIdOrThrow(id);
        if (existing.getStatus() == PaymentStatus.APPLIED) {
            throw new ConflictException("Payment is already APPLIED");
        }
        if (existing.getStatus() == PaymentStatus.FAILED) {
            throw new ConflictException(
                    "Failed payment cannot be retried; submit a new payment with a new Idempotency-Key"
            );
        }
        return syncExistingPending(existing, apimAssertion, workspaceToken, correlationId);
    }

    private PaymentResult syncExistingPending(
            Payment existing,
            String apimAssertion,
            String workspaceToken,
            String correlationId
    ) {
        SyncResult syncResult = invoicePaymentClient.syncPayment(
                existing.getInvoiceId(),
                existing.getAmount(),
                existing.getMethod(),
                existing.getReference(),
                existing.getIdempotencyKey(),
                apimAssertion,
                workspaceToken,
                correlationId
        );

        return switch (syncResult) {
            case SyncResult.Applied ignored ->
                    new PaymentResult(persistenceService.markApplied(existing.getId()), HttpStatus.OK, false);
            case SyncResult.ClientRejected rejected -> {
                int code = rejected.status().value();
                if (code == HttpStatus.UNAUTHORIZED.value() || code == HttpStatus.FORBIDDEN.value()) {
                    throw new UpstreamClientException(rejected.status(), rejected.problemDetail());
                }
                String error = InvoicePaymentClient.sanitizeError(rejected.problemDetail().getDetail());
                PaymentResponse updated = persistenceService.markFailed(existing.getId(), error);
                if (updated.getStatus() == PaymentStatus.APPLIED) {
                    yield new PaymentResult(updated, HttpStatus.OK, false);
                }
                throw new UpstreamClientException(rejected.status(), rejected.problemDetail());
            }
            case SyncResult.TransientFailure failure -> {
                PaymentResponse updated = persistenceService.markPendingSync(existing.getId(), failure.sanitizedError());
                HttpStatus status = updated.getStatus() == PaymentStatus.APPLIED ? HttpStatus.OK : HttpStatus.ACCEPTED;
                yield new PaymentResult(updated, status, false);
            }
        };
    }

    private PaymentResult persistNewApplied(NewPaymentCommand cmd) {
        try {
            return new PaymentResult(persistenceService.saveNewApplied(cmd), HttpStatus.CREATED, true);
        } catch (DataIntegrityViolationException ex) {
            PaymentResponse resolved = persistenceService.resolveAfterDuplicateInsert(
                    cmd.idempotencyKey(), cmd.requestHash(), true
            );
            return new PaymentResult(resolved, HttpStatus.OK, false);
        }
    }

    private PaymentResult persistNewPending(NewPaymentCommand cmd, String sanitizedError) {
        try {
            return new PaymentResult(persistenceService.saveNewPendingSync(cmd, sanitizedError), HttpStatus.ACCEPTED, true);
        } catch (DataIntegrityViolationException ex) {
            PaymentResponse resolved = persistenceService.resolveAfterDuplicateInsert(
                    cmd.idempotencyKey(), cmd.requestHash(), false
            );
            HttpStatus status = resolved.getStatus() == PaymentStatus.APPLIED ? HttpStatus.OK : HttpStatus.ACCEPTED;
            return new PaymentResult(resolved, status, false);
        }
    }

    private static Specification<Payment> buildSearchSpecification(
            UUID invoiceId,
            PaymentStatus status,
            PaymentMethod method,
            LocalDate from,
            LocalDate to
    ) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (invoiceId != null) {
                predicates.add(cb.equal(root.get("invoiceId"), invoiceId));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (method != null) {
                predicates.add(cb.equal(root.get("method"), method));
            }
            if (from != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("paymentDate"), from));
            }
            if (to != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("paymentDate"), to));
            }
            return predicates.isEmpty() ? cb.conjunction() : cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    private static String normalizeIdempotencyKey(String rawKey) {
        if (rawKey == null) {
            throw new IllegalArgumentException("Idempotency-Key header is required");
        }
        String trimmed = rawKey.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("Idempotency-Key header must not be blank");
        }
        if (trimmed.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new IllegalArgumentException("Idempotency-Key header must be at most 128 characters");
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c < 0x20 || c == 0x7F) {
                throw new IllegalArgumentException("Idempotency-Key header must not contain control characters");
            }
        }
        return trimmed;
    }

    private static BigDecimal normalizeAmount(BigDecimal rawAmount) {
        if (rawAmount == null) {
            throw new IllegalArgumentException("Payment amount is required");
        }
        BigDecimal scaled = rawAmount.setScale(2, RoundingMode.UNNECESSARY);
        if (scaled.signum() <= 0) {
            throw new IllegalArgumentException("Payment amount must be greater than 0");
        }
        return scaled;
    }

    static String hashRequest(
            UUID invoiceId,
            BigDecimal amount,
            PaymentMethod method,
            String reference,
            LocalDate paymentDate,
            String notes
    ) {
        StringBuilder canonical = new StringBuilder();
        appendToken(canonical, invoiceId.toString());
        appendToken(canonical, amount.toPlainString());
        appendToken(canonical, method.name());
        appendToken(canonical, reference != null ? reference : "");
        appendToken(canonical, paymentDate.toString());
        appendToken(canonical, notes != null ? notes : "");
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }

    private static void appendToken(StringBuilder sb, String value) {
        sb.append(value.length()).append(':').append(value).append('|');
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String requireUserSub() {
        String userId = TenantContext.getUserId();
        if (userId == null || userId.isBlank()) {
            throw new IllegalStateException("Authenticated user subject not set");
        }
        return userId;
    }

    public record PaymentResult(PaymentResponse response, HttpStatus status, boolean created) {
    }
}
