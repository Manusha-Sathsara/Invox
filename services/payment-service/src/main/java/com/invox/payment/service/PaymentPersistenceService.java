package com.invox.payment.service;

import com.invox.payment.dto.PaymentResponse;
import com.invox.payment.entity.Payment;
import com.invox.payment.entity.PaymentMethod;
import com.invox.payment.entity.PaymentStatus;
import com.invox.payment.exception.ConflictException;
import com.invox.payment.exception.ResourceNotFoundException;
import com.invox.payment.repository.PaymentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Short, isolated transactional persistence operations so no database connection or row lock
 * is ever held while calling {@code invoice-service} over HTTP.
 */
@Service
@RequiredArgsConstructor
public class PaymentPersistenceService {

    private final PaymentRepository paymentRepository;

    @Transactional(readOnly = true)
    public Optional<Payment> findByIdempotencyKey(String idempotencyKey) {
        return paymentRepository.findByIdempotencyKey(idempotencyKey);
    }

    @Transactional(readOnly = true)
    public Payment findByIdOrThrow(UUID id) {
        return paymentRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Payment not found with ID: " + id));
    }

    @Transactional(readOnly = true)
    public Page<PaymentResponse> search(Specification<Payment> spec, Pageable pageable) {
        return paymentRepository.findAll(spec, pageable).map(PaymentResponse::from);
    }

    @Transactional(readOnly = true)
    public List<PaymentResponse> findByInvoiceId(UUID invoiceId) {
        return paymentRepository.findByInvoiceIdOrderByCreatedAtDesc(invoiceId)
                .stream()
                .map(PaymentResponse::from)
                .toList();
    }

    @Transactional
    public PaymentResponse saveNewApplied(NewPaymentCommand cmd) {
        Payment payment = buildNewPayment(cmd, PaymentStatus.APPLIED, 1, null);
        return PaymentResponse.from(paymentRepository.saveAndFlush(payment));
    }

    @Transactional
    public PaymentResponse saveNewPendingSync(NewPaymentCommand cmd, String sanitizedError) {
        Payment payment = buildNewPayment(cmd, PaymentStatus.PENDING_SYNC, 1, sanitizedError);
        return PaymentResponse.from(paymentRepository.saveAndFlush(payment));
    }

    @Transactional
    public PaymentResponse markApplied(UUID paymentId) {
        Payment payment = findByIdOrThrow(paymentId);
        if (payment.getStatus() == PaymentStatus.APPLIED) {
            return PaymentResponse.from(payment);
        }
        payment.setStatus(PaymentStatus.APPLIED);
        payment.setSyncAttempts(payment.getSyncAttempts() + 1);
        payment.setLastSyncError(null);
        return PaymentResponse.from(paymentRepository.saveAndFlush(payment));
    }

    @Transactional
    public PaymentResponse markPendingSync(UUID paymentId, String sanitizedError) {
        Payment payment = findByIdOrThrow(paymentId);
        if (payment.getStatus() != PaymentStatus.PENDING_SYNC) {
            return PaymentResponse.from(payment);
        }
        payment.setStatus(PaymentStatus.PENDING_SYNC);
        payment.setSyncAttempts(payment.getSyncAttempts() + 1);
        payment.setLastSyncError(sanitizedError);
        return PaymentResponse.from(paymentRepository.saveAndFlush(payment));
    }

    @Transactional
    public PaymentResponse markFailed(UUID paymentId, String sanitizedError) {
        Payment payment = findByIdOrThrow(paymentId);
        if (payment.getStatus() != PaymentStatus.PENDING_SYNC) {
            return PaymentResponse.from(payment);
        }
        payment.setStatus(PaymentStatus.FAILED);
        payment.setSyncAttempts(payment.getSyncAttempts() + 1);
        payment.setLastSyncError(sanitizedError);
        return PaymentResponse.from(paymentRepository.saveAndFlush(payment));
    }

    @Transactional
    public PaymentResponse resolveAfterDuplicateInsert(
            String idempotencyKey,
            String requestHash,
            boolean upstreamApplied
    ) {
        Payment existing = paymentRepository.findByIdempotencyKey(idempotencyKey)
                .orElseThrow(() -> new ConflictException("Idempotency-Key conflict detected"));
        if (!existing.getRequestHash().equals(requestHash)) {
            throw new ConflictException("Idempotency-Key has already been used with a different request payload");
        }
        if (upstreamApplied && existing.getStatus() == PaymentStatus.PENDING_SYNC) {
            existing.setStatus(PaymentStatus.APPLIED);
            existing.setSyncAttempts(existing.getSyncAttempts() + 1);
            existing.setLastSyncError(null);
            return PaymentResponse.from(paymentRepository.saveAndFlush(existing));
        }
        if (!upstreamApplied && existing.getStatus() == PaymentStatus.FAILED) {
            throw new ConflictException(
                    "Payment for this Idempotency-Key previously failed and cannot be retried; use a new Idempotency-Key"
            );
        }
        return PaymentResponse.from(existing);
    }

    private static Payment buildNewPayment(
            NewPaymentCommand cmd,
            PaymentStatus status,
            int syncAttempts,
            String lastSyncError
    ) {
        Payment payment = new Payment();
        payment.setInvoiceId(cmd.invoiceId());
        payment.setIdempotencyKey(cmd.idempotencyKey());
        payment.setRequestHash(cmd.requestHash());
        payment.setAmount(cmd.amount());
        payment.setMethod(cmd.method());
        payment.setReference(cmd.reference());
        payment.setPaymentDate(cmd.paymentDate());
        payment.setNotes(cmd.notes());
        payment.setStatus(status);
        payment.setSyncAttempts(syncAttempts);
        payment.setLastSyncError(lastSyncError);
        payment.setCreatedBySub(cmd.createdBySub());
        return payment;
    }

    public record NewPaymentCommand(
            UUID invoiceId,
            String idempotencyKey,
            String requestHash,
            BigDecimal amount,
            PaymentMethod method,
            String reference,
            LocalDate paymentDate,
            String notes,
            String createdBySub
    ) {
    }
}
