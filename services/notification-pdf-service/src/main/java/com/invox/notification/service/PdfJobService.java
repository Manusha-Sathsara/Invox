package com.invox.notification.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.invox.notification.dto.InvoiceSnapshot;
import com.invox.notification.dto.PdfJobResponse;
import com.invox.notification.entity.PdfJob;
import com.invox.notification.entity.PdfJobStatus;
import com.invox.notification.exception.ConflictException;
import com.invox.notification.exception.ResourceNotFoundException;
import com.invox.notification.queue.PdfJobQueue;
import com.invox.notification.repository.PdfJobRepository;
import com.invox.notification.storage.PdfStoragePort;
import com.invox.notification.storage.StoredPdf;
import com.invox.security.TenantContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class PdfJobService {

    private static final UUID NIL_TENANT = new UUID(0L, 0L);

    private final InvoiceReadClient invoiceReadClient;
    private final TenantReadClient tenantReadClient;
    private final PdfJobQueue pdfJobQueue;
    private final PdfJobRepository pdfJobRepository;
    private final PdfStoragePort pdfStoragePort;
    private final ObjectMapper objectMapper;

    public PdfJobResponse enqueuePdfJob(
            UUID invoiceId,
            String apimAssertion,
            String workspaceToken,
            String correlationId
    ) {
        UUID tenantId = requireTenantId();
        String requestedBySub = requireUserSub();

        InvoiceSnapshot snapshot = invoiceReadClient.fetchInvoice(
                invoiceId,
                tenantId,
                apimAssertion,
                workspaceToken,
                correlationId
        );
        tenantReadClient.resolveWorkspaceName(apimAssertion, workspaceToken, correlationId)
                .ifPresent(snapshot::setWorkspaceName);

        String snapshotJson = serializeSnapshot(snapshot);
        PdfJob job = pdfJobQueue.enqueue(tenantId, invoiceId, snapshot.getVersion(), snapshotJson, requestedBySub);
        if (job.getStatus() == PdfJobStatus.READY
                && pdfStoragePort.load(tenantId, job.getArtifactKey()).isEmpty()) {
            log.info("Stored PDF artifact missing or expired for pdf_job id={} tenant={} key={}; resetting to PENDING",
                    job.getId(), tenantId, job.getArtifactKey());
            job = pdfJobQueue.resetReadyToPending(job.getId(), tenantId, snapshotJson);
        }
        return PdfJobResponse.from(job);
    }

    @Transactional(readOnly = true)
    public PdfJobResponse getJob(UUID invoiceId, UUID jobId) {
        UUID tenantId = requireTenantId();
        PdfJob job = pdfJobRepository.findByIdAndTenantIdAndInvoiceId(jobId, tenantId, invoiceId)
                .orElseThrow(() -> new ResourceNotFoundException("PDF job not found"));
        return PdfJobResponse.from(job);
    }

    @Transactional(readOnly = true)
    public PdfJob getReadyJobForDownload(UUID invoiceId, UUID jobId) {
        UUID tenantId = requireTenantId();
        PdfJob job = pdfJobRepository.findByIdAndTenantIdAndInvoiceId(jobId, tenantId, invoiceId)
                .orElseThrow(() -> new ResourceNotFoundException("PDF job not found"));
        if (job.getStatus() != PdfJobStatus.READY) {
            throw new ConflictException("PDF job is not ready yet (current status: " + job.getStatus() + ")");
        }
        return job;
    }

    @Transactional(readOnly = true)
    public StoredPdf loadArtifact(PdfJob job) {
        UUID tenantId = requireTenantId();
        if (!tenantId.equals(job.getTenantId())) {
            throw new ResourceNotFoundException("PDF artifact not found");
        }
        return pdfStoragePort.load(tenantId, job.getArtifactKey())
                .orElseThrow(() -> new ResourceNotFoundException("PDF artifact not found or expired"));
    }

    @Transactional(readOnly = true)
    public Page<PdfJobResponse> listDeadLetterJobs(Pageable pageable) {
        UUID tenantId = requireTenantId();
        return pdfJobRepository.findByTenantIdAndStatus(tenantId, PdfJobStatus.DEAD_LETTER, pageable)
                .map(PdfJobResponse::from);
    }

    @Transactional
    public PdfJobResponse retryDeadLetterJob(UUID jobId) {
        UUID tenantId = requireTenantId();
        PdfJob job = pdfJobRepository.findByIdAndTenantId(jobId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("PDF job not found"));
        if (job.getStatus() != PdfJobStatus.DEAD_LETTER) {
            throw new ConflictException("Only DEAD_LETTER jobs can be retried (current status: " + job.getStatus() + ")");
        }
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        job.setStatus(PdfJobStatus.PENDING);
        job.setAttempts(0);
        job.setLockedBy(null);
        job.setLockedUntil(null);
        job.setNextRunAt(now);
        job.setLastError(null);
        job.setUpdatedAt(now);
        PdfJob saved = pdfJobRepository.save(job);
        log.info("Reset DEAD_LETTER pdf_job id={} for tenant={} back to PENDING", jobId, tenantId);
        return PdfJobResponse.from(saved);
    }

    public String resolveDownloadFilename(PdfJob job) {
        try {
            InvoiceSnapshot snapshot = objectMapper.readValue(job.getInvoiceSnapshotJson(), InvoiceSnapshot.class);
            if (snapshot.getInvoiceNumber() != null && !snapshot.getInvoiceNumber().isBlank()) {
                String sanitized = snapshot.getInvoiceNumber()
                        .replaceAll("[^A-Za-z0-9._-]", "-")
                        .replaceAll("-+", "-")
                        .replaceAll("^-|-$", "");
                if (!sanitized.isBlank()) {
                    return sanitized + ".pdf";
                }
            }
        } catch (Exception ex) {
            log.debug("Falling back to invoiceId filename for pdf_job id={}: {}", job.getId(), ex.getMessage());
        }
        return "invoice-" + job.getInvoiceId() + ".pdf";
    }

    private String serializeSnapshot(InvoiceSnapshot snapshot) {
        try {
            return objectMapper.writeValueAsString(snapshot);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize invoice snapshot", ex);
        }
    }

    private static UUID requireTenantId() {
        UUID tenantId = TenantContext.getTenantId();
        if (tenantId == null || NIL_TENANT.equals(tenantId)) {
            throw new IllegalStateException("TenantContext not set");
        }
        return tenantId;
    }

    private static String requireUserSub() {
        String sub = TenantContext.getUserId();
        if (sub == null || sub.isBlank()) {
            throw new IllegalStateException("Authenticated user subject missing from TenantContext");
        }
        return sub;
    }
}
