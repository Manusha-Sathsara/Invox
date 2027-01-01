package com.invox.notification.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.invox.notification.config.MailProperties;
import com.invox.notification.dto.InvoiceSnapshot;
import com.invox.notification.entity.EmailOutbox;
import com.invox.notification.queue.EmailOutboxQueue;
import jakarta.annotation.PreDestroy;
import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Bounded background worker dispatching queued emails from {@link EmailOutboxQueue}.
 * When an outbox record carries a persisted {@code invoice_snapshot_json}, renders the OpenPDF
 * document in-memory and attaches it as {@code application/pdf} alongside the styled HTML invoice.
 */
@Slf4j
@Component
public class EmailOutboxWorker {

    private final EmailOutboxQueue emailOutboxQueue;
    private final ObjectProvider<JavaMailSender> mailSenderProvider;
    private final MailProperties mailProperties;
    private final PdfGeneratorService pdfGeneratorService;
    private final ObjectMapper objectMapper;
    private final String workerId;
    private final Semaphore concurrencySemaphore;
    private final ExecutorService executorService;

    @Autowired
    public EmailOutboxWorker(
            EmailOutboxQueue emailOutboxQueue,
            ObjectProvider<JavaMailSender> mailSenderProvider,
            MailProperties mailProperties,
            PdfGeneratorService pdfGeneratorService,
            ObjectMapper objectMapper
    ) {
        this.emailOutboxQueue = emailOutboxQueue;
        this.mailSenderProvider = mailSenderProvider;
        this.mailProperties = mailProperties;
        this.pdfGeneratorService = pdfGeneratorService;
        this.objectMapper = objectMapper;
        this.workerId = "mail-worker-" + UUID.randomUUID().toString().substring(0, 8);
        int concurrency = Math.max(1, mailProperties.getWorkerConcurrency());
        this.concurrencySemaphore = new Semaphore(concurrency);
        AtomicInteger threadIdx = new AtomicInteger(1);
        this.executorService = Executors.newFixedThreadPool(concurrency, runnable -> {
            Thread t = new Thread(runnable, "email-outbox-worker-" + threadIdx.getAndIncrement());
            t.setDaemon(true);
            return t;
        });
    }

    @Scheduled(fixedDelayString = "${invox.mail.poll-interval-ms:2000}")
    public void scheduledPoll() {
        if (!mailProperties.isSchedulingEnabled()) {
            return;
        }
        processOnce();
    }

    @Scheduled(fixedDelayString = "${invox.mail.reclaim-interval-ms:15000}")
    public void scheduledReclaim() {
        if (!mailProperties.isSchedulingEnabled()) {
            return;
        }
        reclaimExpiredLeases();
    }

    public int reclaimExpiredLeases() {
        return emailOutboxQueue.reclaimExpiredLeases(Instant.now());
    }

    public int processOnce() {
        int available = concurrencySemaphore.availablePermits();
        if (available <= 0) {
            return 0;
        }
        int maxBatch = Math.min(Math.max(1, mailProperties.getBatchSize()), available);
        Duration leaseDuration = Duration.ofSeconds(Math.max(1L, mailProperties.getLeaseSeconds()));

        List<EmailOutbox> claimed = emailOutboxQueue.claimNextBatch(
                workerId,
                maxBatch,
                Math.max(1, mailProperties.getMaxPerTenant()),
                leaseDuration
        );
        if (claimed.isEmpty()) {
            return 0;
        }

        List<Future<?>> futures = new ArrayList<>(claimed.size());
        for (EmailOutbox email : claimed) {
            if (!concurrencySemaphore.tryAcquire()) {
                if (!emailOutboxQueue.markFailedOrDeadLetter(email.getId(), workerId, "Mail worker concurrency exhausted", Instant.now())) {
                    log.warn("Worker {} lost lease before marking email_outbox id={} failed (concurrency exhausted)", workerId, email.getId());
                }
                continue;
            }
            futures.add(executorService.submit(() -> {
                try {
                    processSingleEmail(email);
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
                log.warn("Interrupted waiting for email outbox completion", ex);
                break;
            } catch (Exception ex) {
                log.error("Unexpected email worker task error", ex);
            }
        }
        return claimed.size();
    }

    void processSingleEmail(EmailOutbox email) {
        if (!mailProperties.isEnabled()) {
            log.info("Mail delivery disabled (invox.mail.enabled=false); recorded simulated send for email id={} to='{}' subject='{}' hasAttachment={}",
                    email.getId(), email.getRecipientEmail(), email.getSubject(),
                    email.getInvoiceSnapshotJson() != null && !email.getInvoiceSnapshotJson().isBlank());
            if (!emailOutboxQueue.markSent(email.getId(), workerId)) {
                log.warn("Worker {} lost lease before marking simulated email_outbox id={} SENT", workerId, email.getId());
            }
            return;
        }
        try {
            JavaMailSender mailSender = mailSenderProvider.getIfAvailable();
            if (mailSender == null) {
                throw new IllegalStateException("Mail delivery is enabled but no JavaMailSender bean is configured");
            }
            MimeMessage message = mailSender.createMimeMessage();
            boolean attachPdf = email.getInvoiceSnapshotJson() != null && !email.getInvoiceSnapshotJson().isBlank();
            if (attachPdf) {
                InvoiceSnapshot snapshot = objectMapper.readValue(email.getInvoiceSnapshotJson(), InvoiceSnapshot.class);
                byte[] pdfBytes = pdfGeneratorService.generateInvoicePdf(snapshot);
                String safeFilename = EmailOutboxService.buildSafePdfFilename(
                        email.getAttachmentFilename() != null && email.getAttachmentFilename().endsWith(".pdf")
                                ? email.getAttachmentFilename().substring(0, email.getAttachmentFilename().length() - 4)
                                : snapshot.getInvoiceNumber(),
                        email.getInvoiceId()
                );

                MimeMessageHelper helper = new MimeMessageHelper(message, MimeMessageHelper.MULTIPART_MODE_MIXED_RELATED, "UTF-8");
                helper.setFrom(mailProperties.getFrom());
                helper.setTo(email.getRecipientEmail());
                helper.setSubject(email.getSubject());
                helper.setText(buildPlainTextFallback(snapshot, safeFilename), email.getBodyHtml());
                helper.addAttachment(safeFilename, new ByteArrayResource(pdfBytes), MediaType.APPLICATION_PDF_VALUE);
            } else {
                MimeMessageHelper helper = new MimeMessageHelper(message, false, "UTF-8");
                helper.setFrom(mailProperties.getFrom());
                helper.setTo(email.getRecipientEmail());
                helper.setSubject(email.getSubject());
                helper.setText(email.getBodyHtml(), true);
            }
            mailSender.send(message);

            if (!emailOutboxQueue.markSent(email.getId(), workerId)) {
                log.warn("Worker {} lost lease before marking email_outbox id={} SENT", workerId, email.getId());
                return;
            }
            log.info("Sent email outbox id={} to='{}' pdfAttached={}", email.getId(), email.getRecipientEmail(), attachPdf);
        } catch (Exception ex) {
            String message = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
            log.warn("Email outbox id={} failed on attempt {}/{}: {}",
                    email.getId(), email.getAttempts(), email.getMaxAttempts(), message);
            if (!emailOutboxQueue.markFailedOrDeadLetter(email.getId(), workerId, message, Instant.now())) {
                log.warn("Worker {} lost lease before recording failure for email_outbox id={}", workerId, email.getId());
            }
        }
    }

    private static String buildPlainTextFallback(InvoiceSnapshot snapshot, String attachmentFilename) {
        String workspace = snapshot.getWorkspaceName() != null && !snapshot.getWorkspaceName().isBlank()
                ? snapshot.getWorkspaceName() : "Invox";
        String invNum = snapshot.getInvoiceNumber() != null ? snapshot.getInvoiceNumber() : "Invoice";
        String currency = snapshot.getCurrency() != null ? snapshot.getCurrency().toUpperCase(Locale.ROOT) : "USD";
        BigDecimal total = snapshot.getTotalAmount() != null ? snapshot.getTotalAmount() : BigDecimal.ZERO;
        BigDecimal balance = snapshot.getBalanceDue() != null ? snapshot.getBalanceDue() : total;
        DecimalFormat df = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.US));

        StringBuilder sb = new StringBuilder();
        sb.append("Invoice ").append(invNum).append(" from ").append(workspace).append("\n\n")
                .append("Status: ").append(snapshot.getStatus() != null ? snapshot.getStatus() : "SENT").append("\n")
                .append("Total: ").append(currency).append(" ").append(df.format(total)).append("\n")
                .append("Balance Due: ").append(currency).append(" ").append(df.format(balance)).append("\n");
        if (snapshot.getDueDate() != null) {
            sb.append("Due Date: ").append(snapshot.getDueDate()).append("\n");
        }
        sb.append("\nA PDF copy of this invoice is attached as ").append(attachmentFilename).append(".\n");
        return sb.toString();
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
