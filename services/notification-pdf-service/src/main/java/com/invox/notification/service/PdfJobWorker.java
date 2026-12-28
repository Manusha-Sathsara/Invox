package com.invox.notification.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.invox.notification.config.PdfQueueProperties;
import com.invox.notification.dto.InvoiceSnapshot;
import com.invox.notification.entity.PdfJob;
import com.invox.notification.queue.PdfJobQueue;
import com.invox.notification.storage.PdfStoragePort;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Bounded background worker executing asynchronous OpenPDF rendering jobs claimed from
 * {@link PdfJobQueue}. Runs safely outside HTTP {@code TenantContext}.
 */
@Slf4j
@Component
public class PdfJobWorker {

    private final PdfJobQueue pdfJobQueue;
    private final PdfGeneratorService pdfGeneratorService;
    private final PdfStoragePort pdfStoragePort;
    private final ObjectMapper objectMapper;
    private final PdfQueueProperties properties;
    private final String workerId;
    private final Semaphore concurrencySemaphore;
    private final ExecutorService executorService;

    public PdfJobWorker(
            PdfJobQueue pdfJobQueue,
            PdfGeneratorService pdfGeneratorService,
            PdfStoragePort pdfStoragePort,
            ObjectMapper objectMapper,
            PdfQueueProperties properties
    ) {
        this.pdfJobQueue = pdfJobQueue;
        this.pdfGeneratorService = pdfGeneratorService;
        this.pdfStoragePort = pdfStoragePort;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.workerId = "pdf-worker-" + UUID.randomUUID().toString().substring(0, 8);
        int concurrency = Math.max(1, properties.getWorkerConcurrency());
        this.concurrencySemaphore = new Semaphore(concurrency);
        AtomicInteger threadIdx = new AtomicInteger(1);
        this.executorService = Executors.newFixedThreadPool(concurrency, runnable -> {
            Thread t = new Thread(runnable, "pdf-job-worker-" + threadIdx.getAndIncrement());
            t.setDaemon(true);
            return t;
        });
    }

    @Scheduled(fixedDelayString = "${invox.pdf.poll-interval-ms:2000}")
    public void scheduledPoll() {
        if (!properties.isSchedulingEnabled()) {
            return;
        }
        processOnce();
    }

    @Scheduled(fixedDelayString = "${invox.pdf.reclaim-interval-ms:15000}")
    public void scheduledReclaim() {
        if (!properties.isSchedulingEnabled()) {
            return;
        }
        reclaimExpiredLeases();
    }

    public int reclaimExpiredLeases() {
        return pdfJobQueue.reclaimExpiredLeases(Instant.now());
    }

    /**
     * Claims up to {@code min(batchSize, availablePermits)} jobs, executes them on the bounded
     * worker pool, and waits for the batch to finish before returning (deterministic in tests).
     */
    public int processOnce() {
        int available = concurrencySemaphore.availablePermits();
        if (available <= 0) {
            return 0;
        }
        int maxBatch = Math.min(Math.max(1, properties.getBatchSize()), available);
        Duration leaseDuration = Duration.ofSeconds(Math.max(1L, properties.getLeaseSeconds()));

        List<PdfJob> claimed = pdfJobQueue.claimNextBatch(
                workerId,
                maxBatch,
                Math.max(1, properties.getMaxPerTenant()),
                leaseDuration
        );
        if (claimed.isEmpty()) {
            return 0;
        }

        List<Future<?>> futures = new ArrayList<>(claimed.size());
        for (PdfJob job : claimed) {
            if (!concurrencySemaphore.tryAcquire()) {
                if (!pdfJobQueue.markFailedOrDeadLetter(job.getId(), workerId, "Worker concurrency exhausted", Instant.now())) {
                    log.warn("Worker {} lost lease before marking pdf_job id={} failed (concurrency exhausted)", workerId, job.getId());
                }
                continue;
            }
            futures.add(executorService.submit(() -> {
                try {
                    processSingleJob(job);
                } finally {
                    concurrencySemaphore.release();
                }
            }));
        }

        for (Future<?> future : futures) {
            try {
                future.get();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                log.warn("Interrupted waiting for PDF job completion", ex);
                break;
            } catch (Exception ex) {
                log.error("Unexpected worker task error", ex);
            }
        }
        return claimed.size();
    }

    void processSingleJob(PdfJob job) {
        try {
            InvoiceSnapshot snapshot = objectMapper.readValue(job.getInvoiceSnapshotJson(), InvoiceSnapshot.class);
            byte[] pdfBytes = pdfGeneratorService.generateInvoicePdf(snapshot);
            String etag = sha256Hex(pdfBytes);
            String artifactKey = buildArtifactKey(job.getTenantId(), job.getInvoiceId(), job.getInvoiceVersion());
            Instant expiresAt = properties.getArtifactTtlHours() > 0
                    ? Instant.now().plus(Duration.ofHours(properties.getArtifactTtlHours()))
                    : null;

            pdfStoragePort.store(job.getTenantId(), artifactKey, pdfBytes, etag, expiresAt);
            if (!pdfJobQueue.markReady(job.getId(), workerId, artifactKey, etag, pdfBytes.length)) {
                log.warn("Worker {} lost lease before marking pdf_job id={} READY", workerId, job.getId());
                return;
            }
            log.info("PDF job id={} completed (invoiceId={} v{} bytes={} etag={})",
                    job.getId(), job.getInvoiceId(), job.getInvoiceVersion(), pdfBytes.length, etag);
        } catch (Exception ex) {
            String message = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
            log.warn("PDF job id={} failed on attempt {}/{}: {}",
                    job.getId(), job.getAttempts(), job.getMaxAttempts(), message);
            if (!pdfJobQueue.markFailedOrDeadLetter(job.getId(), workerId, message, Instant.now())) {
                log.warn("Worker {} lost lease before recording failure for pdf_job id={}", workerId, job.getId());
            }
        }
    }

    static String buildArtifactKey(UUID tenantId, UUID invoiceId, long version) {
        return "tenant/" + tenantId + "/invoices/" + invoiceId + "/v" + version + ".pdf";
    }

    static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }

    @PreDestroy
    public void shutdown() {
        executorService.shutdown();
        try {
            if (!executorService.awaitTermination(5, TimeUnit.SECONDS)) {
                executorService.shutdownNow();
            }
        } catch (InterruptedException ex) {
            executorService.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
