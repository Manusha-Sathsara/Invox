package com.invox.notification.service;

import com.invox.notification.config.MailProperties;
import com.invox.notification.entity.EmailOutbox;
import com.invox.notification.queue.EmailOutboxQueue;
import jakarta.annotation.PreDestroy;
import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Bounded background worker dispatching queued emails from {@link EmailOutboxQueue}.
 * Mailpit-safe by default: when {@code invox.mail.enabled=false}, logs the simulated dispatch cleanly
 * and marks the outbox record {@code SENT} without attempting SMTP connections.
 */
@Slf4j
@Component
public class EmailOutboxWorker {

    private final EmailOutboxQueue emailOutboxQueue;
    private final ObjectProvider<JavaMailSender> mailSenderProvider;
    private final MailProperties mailProperties;
    private final String workerId;
    private final Semaphore concurrencySemaphore;
    private final ExecutorService executorService;

    public EmailOutboxWorker(
            EmailOutboxQueue emailOutboxQueue,
            ObjectProvider<JavaMailSender> mailSenderProvider,
            MailProperties mailProperties
    ) {
        this.emailOutboxQueue = emailOutboxQueue;
        this.mailSenderProvider = mailSenderProvider;
        this.mailProperties = mailProperties;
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
            log.info("Mail delivery disabled (invox.mail.enabled=false); recorded simulated send for email id={} to='{}' subject='{}'",
                    email.getId(), email.getRecipientEmail(), email.getSubject());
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
            MimeMessageHelper helper = new MimeMessageHelper(message, false, "UTF-8");
            helper.setFrom(mailProperties.getFrom());
            helper.setTo(email.getRecipientEmail());
            helper.setSubject(email.getSubject());
            helper.setText(email.getBodyHtml(), true);
            mailSender.send(message);

            if (!emailOutboxQueue.markSent(email.getId(), workerId)) {
                log.warn("Worker {} lost lease before marking email_outbox id={} SENT", workerId, email.getId());
                return;
            }
            log.info("Sent email outbox id={} to='{}'", email.getId(), email.getRecipientEmail());
        } catch (Exception ex) {
            String message = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
            log.warn("Email outbox id={} failed on attempt {}/{}: {}",
                    email.getId(), email.getAttempts(), email.getMaxAttempts(), message);
            if (!emailOutboxQueue.markFailedOrDeadLetter(email.getId(), workerId, message, Instant.now())) {
                log.warn("Worker {} lost lease before recording failure for email_outbox id={}", workerId, email.getId());
            }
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
