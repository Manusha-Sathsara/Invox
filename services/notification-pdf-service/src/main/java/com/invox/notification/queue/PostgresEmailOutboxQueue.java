package com.invox.notification.queue;

import com.invox.notification.config.MailProperties;
import com.invox.notification.entity.EmailOutbox;
import com.invox.notification.entity.EmailStatus;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * PostgreSQL {@code FOR UPDATE SKIP LOCKED} implementation of {@link EmailOutboxQueue} with an H2
 * synchronized fallback honoring identical idempotency, backoff, lease, and fairness semantics.
 */
@Slf4j
@Repository
public class PostgresEmailOutboxQueue implements EmailOutboxQueue {

    private static final UUID NIL_TENANT = new UUID(0L, 0L);
    private static final int MAX_ERROR_LENGTH = 1000;
    private static final int MAX_ENQUEUE_RETRIES = 3;

    private static final String SELECT_COLUMNS =
            "id, tenant_id, idempotency_key, recipient_email, subject, body_html, invoice_id, "
                    + "invoice_snapshot_json, attachment_filename, "
                    + "status, attempts, max_attempts, locked_by, locked_until, next_run_at, "
                    + "last_error, created_at, updated_at";

    private static final String SELECT_BY_KEY_SQL =
            "SELECT " + SELECT_COLUMNS + " FROM notification.email_outbox "
                    + "WHERE tenant_id = ? AND idempotency_key = ?";

    private static final String INSERT_H2_SQL =
            "INSERT INTO notification.email_outbox (" + SELECT_COLUMNS + ") "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, NULL, NULL, ?, NULL, ?, ?)";

    private static final String INSERT_PG_SQL =
            "INSERT INTO notification.email_outbox (" + SELECT_COLUMNS + ") "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, NULL, NULL, ?, NULL, ?, ?) "
                    + "ON CONFLICT (tenant_id, idempotency_key) DO NOTHING";

    private static final String ACTIVE_BY_TENANT_SQL =
            "SELECT tenant_id, COUNT(*) AS cnt FROM notification.email_outbox "
                    + "WHERE status = 'PROCESSING' GROUP BY tenant_id";

    private static final String CLAIM_UPDATE_SQL =
            "UPDATE notification.email_outbox "
                    + "SET status = 'PROCESSING', locked_by = ?, locked_until = ?, "
                    + "attempts = attempts + 1, updated_at = ? "
                    + "WHERE id = ? AND status = 'PENDING'";

    private static final String RECLAIM_TO_PENDING_SQL =
            "UPDATE notification.email_outbox "
                    + "SET status = 'PENDING', locked_by = NULL, locked_until = NULL, "
                    + "next_run_at = ?, last_error = COALESCE(last_error, 'Worker lease expired; reclaimed'), "
                    + "updated_at = ? "
                    + "WHERE status = 'PROCESSING' AND locked_until <= ? AND attempts < max_attempts";

    private static final String RECLAIM_TO_DLQ_SQL =
            "UPDATE notification.email_outbox "
                    + "SET status = 'DEAD_LETTER', locked_by = NULL, locked_until = NULL, "
                    + "last_error = 'Worker lease expired after max attempts', updated_at = ? "
                    + "WHERE status = 'PROCESSING' AND locked_until <= ? AND attempts >= max_attempts";

    private static final String MARK_SENT_SQL =
            "UPDATE notification.email_outbox "
                    + "SET status = 'SENT', locked_by = NULL, locked_until = NULL, "
                    + "last_error = NULL, updated_at = ? "
                    + "WHERE id = ? AND status = 'PROCESSING' AND locked_by = ?";

    private static final String SELECT_ATTEMPTS_SQL =
            "SELECT attempts, max_attempts FROM notification.email_outbox "
                    + "WHERE id = ? AND status = 'PROCESSING' AND locked_by = ?";

    private static final String MARK_RETRY_SQL =
            "UPDATE notification.email_outbox "
                    + "SET status = 'PENDING', locked_by = NULL, locked_until = NULL, "
                    + "next_run_at = ?, last_error = ?, updated_at = ? "
                    + "WHERE id = ? AND status = 'PROCESSING' AND locked_by = ?";

    private static final String MARK_DEAD_LETTER_SQL =
            "UPDATE notification.email_outbox "
                    + "SET status = 'DEAD_LETTER', locked_by = NULL, locked_until = NULL, "
                    + "last_error = ?, updated_at = ? "
                    + "WHERE id = ? AND status = 'PROCESSING' AND locked_by = ?";

    private static final RowMapper<EmailOutbox> ROW_MAPPER = PostgresEmailOutboxQueue::mapRow;

    private final JdbcTemplate jdbcTemplate;
    private final DatabaseDialectDetector dialectDetector;
    private final MailProperties mailProperties;
    private final TransactionTemplate requiresNewTx;
    private final TransactionTemplate txTemplate;
    private final Object h2ClaimLock = new Object();

    public PostgresEmailOutboxQueue(
            JdbcTemplate jdbcTemplate,
            DatabaseDialectDetector dialectDetector,
            MailProperties mailProperties,
            PlatformTransactionManager transactionManager
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.dialectDetector = dialectDetector;
        this.mailProperties = mailProperties;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.txTemplate = new TransactionTemplate(transactionManager);
    }

    @Override
    public EmailOutbox enqueue(
            UUID tenantId,
            String idempotencyKey,
            String recipientEmail,
            String subject,
            String bodyHtml,
            UUID invoiceId,
            String invoiceSnapshotJson,
            String attachmentFilename
    ) {
        if (tenantId == null || NIL_TENANT.equals(tenantId)) {
            throw new IllegalArgumentException("Valid non-nil tenantId is required");
        }
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 128) {
            throw new IllegalArgumentException("idempotencyKey must be between 1 and 128 characters");
        }
        if (recipientEmail == null || recipientEmail.isBlank()) {
            throw new IllegalArgumentException("recipientEmail must not be blank");
        }
        if (subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("subject must not be blank");
        }
        if (bodyHtml == null || bodyHtml.isBlank()) {
            throw new IllegalArgumentException("bodyHtml must not be blank");
        }

        Optional<EmailOutbox> existing = findByKey(tenantId, idempotencyKey);
        if (existing.isPresent()) {
            return existing.get();
        }

        // Truncate to microseconds so H2/PostgreSQL TIMESTAMPTZ never rounds next_run_at ahead of an immediate claim.
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        int maxAttempts = Math.max(1, mailProperties.getMaxAttempts());
        boolean postgres = dialectDetector.isPostgres();
        String safeSubject = truncate(subject.replaceAll("[\\r\\n]+", " ").trim(), 255);
        String safeRecipient = truncate(recipientEmail.trim(), 255);
        String safeAttachmentFilename = (attachmentFilename == null || attachmentFilename.isBlank())
                ? null
                : truncate(attachmentFilename.trim(), 128);
        String safeSnapshotJson = (invoiceSnapshotJson == null || invoiceSnapshotJson.isBlank())
                ? null
                : invoiceSnapshotJson;

        for (int attempt = 0; attempt < MAX_ENQUEUE_RETRIES; attempt++) {
            UUID emailId = UUID.randomUUID();
            if (postgres) {
                EmailOutbox result = requiresNewTx.execute(status -> {
                    jdbcTemplate.update(
                            INSERT_PG_SQL,
                            emailId,
                            tenantId,
                            idempotencyKey,
                            safeRecipient,
                            safeSubject,
                            bodyHtml,
                            invoiceId,
                            safeSnapshotJson,
                            safeAttachmentFilename,
                            EmailStatus.PENDING.name(),
                            maxAttempts,
                            Timestamp.from(now),
                            Timestamp.from(now),
                            Timestamp.from(now)
                    );
                    return findByKey(tenantId, idempotencyKey).orElse(null);
                });
                if (result != null) {
                    return result;
                }
            } else {
                try {
                    EmailOutbox inserted = requiresNewTx.execute(status -> {
                        jdbcTemplate.update(
                                INSERT_H2_SQL,
                                emailId,
                                tenantId,
                                idempotencyKey,
                                safeRecipient,
                                safeSubject,
                                bodyHtml,
                                invoiceId,
                                safeSnapshotJson,
                                safeAttachmentFilename,
                                EmailStatus.PENDING.name(),
                                maxAttempts,
                                Timestamp.from(now),
                                Timestamp.from(now),
                                Timestamp.from(now)
                        );
                        return findByKey(tenantId, idempotencyKey).orElseThrow();
                    });
                    if (inserted != null) {
                        return inserted;
                    }
                } catch (DataIntegrityViolationException ex) {
                    Optional<EmailOutbox> winner = findByKey(tenantId, idempotencyKey);
                    if (winner.isPresent()) {
                        return winner.get();
                    }
                }
            }
        }

        return findByKey(tenantId, idempotencyKey)
                .orElseThrow(() -> new IllegalStateException("Failed to enqueue or locate email outbox record"));
    }

    @Override
    public List<EmailOutbox> claimNextBatch(String workerId, int maxBatch, int maxPerTenant, Duration leaseDuration) {
        if (workerId == null || workerId.isBlank()) {
            throw new IllegalArgumentException("workerId must not be blank");
        }
        if (maxBatch <= 0 || maxPerTenant <= 0) {
            return List.of();
        }
        Duration effectiveLease = (leaseDuration == null || leaseDuration.isZero() || leaseDuration.isNegative())
                ? Duration.ofSeconds(Math.max(1L, mailProperties.getLeaseSeconds()))
                : leaseDuration;
        String safeWorkerId = truncate(workerId, 64);

        if (dialectDetector.isPostgres()) {
            return txTemplate.execute(status -> claimBatchInternal(safeWorkerId, maxBatch, maxPerTenant, effectiveLease, true));
        }
        synchronized (h2ClaimLock) {
            return txTemplate.execute(status -> claimBatchInternal(safeWorkerId, maxBatch, maxPerTenant, effectiveLease, false));
        }
    }

    private List<EmailOutbox> claimBatchInternal(
            String workerId,
            int maxBatch,
            int maxPerTenant,
            Duration leaseDuration,
            boolean postgres
    ) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Instant lockedUntil = now.plus(leaseDuration);
        Timestamp nowTs = Timestamp.from(now);
        Timestamp lockedUntilTs = Timestamp.from(lockedUntil);

        Map<UUID, Integer> activeByTenant = new HashMap<>();
        Set<UUID> fullTenants = new HashSet<>();
        jdbcTemplate.query(ACTIVE_BY_TENANT_SQL, rs -> {
            UUID tid = rs.getObject("tenant_id", UUID.class);
            int count = rs.getInt("cnt");
            activeByTenant.put(tid, count);
            if (count >= maxPerTenant) {
                fullTenants.add(tid);
            }
        });

        List<EmailOutbox> claimed = new ArrayList<>(maxBatch);
        int windowSize = Math.max(maxBatch * 10, 50);

        while (claimed.size() < maxBatch) {
            List<EmailOutbox> candidates = fetchCandidates(nowTs, fullTenants, windowSize, postgres);
            if (candidates.isEmpty()) {
                break;
            }
            boolean progressed = false;
            for (EmailOutbox candidate : candidates) {
                if (claimed.size() >= maxBatch) {
                    break;
                }
                UUID tid = candidate.getTenantId();
                int currentActive = activeByTenant.getOrDefault(tid, 0);
                if (currentActive >= maxPerTenant) {
                    fullTenants.add(tid);
                    continue;
                }
                int updated = jdbcTemplate.update(
                        CLAIM_UPDATE_SQL,
                        workerId,
                        lockedUntilTs,
                        nowTs,
                        candidate.getId()
                );
                if (updated == 1) {
                    candidate.setStatus(EmailStatus.PROCESSING);
                    candidate.setLockedBy(workerId);
                    candidate.setLockedUntil(lockedUntil);
                    candidate.setAttempts(candidate.getAttempts() + 1);
                    candidate.setUpdatedAt(now);
                    claimed.add(candidate);
                    progressed = true;

                    int nextActive = currentActive + 1;
                    activeByTenant.put(tid, nextActive);
                    if (nextActive >= maxPerTenant) {
                        fullTenants.add(tid);
                    }
                }
            }
            if (candidates.size() < windowSize || !progressed) {
                break;
            }
        }

        return claimed;
    }

    private List<EmailOutbox> fetchCandidates(Timestamp nowTs, Set<UUID> excludedTenants, int limit, boolean postgres) {
        StringBuilder sql = new StringBuilder();
        List<Object> params = new ArrayList<>();
        sql.append("SELECT ").append(SELECT_COLUMNS)
                .append(" FROM notification.email_outbox ")
                .append("WHERE status = 'PENDING' AND next_run_at <= ? ");
        params.add(nowTs);

        if (!excludedTenants.isEmpty()) {
            sql.append("AND tenant_id NOT IN (")
                    .append(String.join(", ", Collections.nCopies(excludedTenants.size(), "?")))
                    .append(") ");
            params.addAll(excludedTenants);
        }

        sql.append("ORDER BY next_run_at ASC, created_at ASC LIMIT ?");
        params.add(limit);

        if (postgres) {
            sql.append(" FOR UPDATE SKIP LOCKED");
        }
        return jdbcTemplate.query(sql.toString(), ROW_MAPPER, params.toArray());
    }

    @Override
    public int reclaimExpiredLeases(Instant now) {
        Timestamp nowTs = Timestamp.from(now.truncatedTo(ChronoUnit.MICROS));
        Integer total = txTemplate.execute(status -> {
            int requeued = jdbcTemplate.update(RECLAIM_TO_PENDING_SQL, nowTs, nowTs, nowTs);
            int deadLettered = jdbcTemplate.update(RECLAIM_TO_DLQ_SQL, nowTs, nowTs);
            return requeued + deadLettered;
        });
        int reclaimed = total == null ? 0 : total;
        if (reclaimed > 0) {
            log.warn("Reclaimed {} expired email outbox lease(s)", reclaimed);
        }
        return reclaimed;
    }

    @Override
    public boolean markSent(UUID emailId, String workerId) {
        String safeWorkerId = requireWorkerId(workerId);
        Timestamp nowTs = Timestamp.from(Instant.now().truncatedTo(ChronoUnit.MICROS));
        int updated = jdbcTemplate.update(MARK_SENT_SQL, nowTs, emailId, safeWorkerId);
        if (updated == 0) {
            log.warn("markSent affected 0 rows for email_outbox id={} workerId={} (lease expired, reclaimed, or owned by another worker)",
                    emailId, safeWorkerId);
            return false;
        }
        return true;
    }

    @Override
    public boolean markFailedOrDeadLetter(UUID emailId, String workerId, String errorMessage, Instant now) {
        String safeWorkerId = requireWorkerId(workerId);
        String sanitized = sanitizeError(errorMessage);
        Instant truncatedNow = now.truncatedTo(ChronoUnit.MICROS);
        Timestamp nowTs = Timestamp.from(truncatedNow);
        String selectSql = dialectDetector.isPostgres() ? SELECT_ATTEMPTS_SQL + " FOR UPDATE" : SELECT_ATTEMPTS_SQL;

        Boolean updatedRow = txTemplate.execute(status -> {
            List<int[]> rows = jdbcTemplate.query(
                    selectSql,
                    (rs, rowNum) -> new int[]{rs.getInt("attempts"), rs.getInt("max_attempts")},
                    emailId,
                    safeWorkerId
            );
            if (rows.isEmpty()) {
                log.warn("markFailedOrDeadLetter affected 0 rows for email_outbox id={} workerId={} (lease expired, reclaimed, or owned by another worker)",
                        emailId, safeWorkerId);
                return false;
            }
            int attempts = rows.get(0)[0];
            int maxAttempts = rows.get(0)[1];
            if (attempts >= maxAttempts) {
                int updated = jdbcTemplate.update(MARK_DEAD_LETTER_SQL, sanitized, nowTs, emailId, safeWorkerId);
                if (updated == 1) {
                    log.error("Email outbox id={} moved to DEAD_LETTER after {} attempts: {}", emailId, attempts, sanitized);
                    return true;
                }
            } else {
                Instant nextRunAt = computeNextRunAt(truncatedNow, attempts);
                int updated = jdbcTemplate.update(
                        MARK_RETRY_SQL,
                        Timestamp.from(nextRunAt),
                        sanitized,
                        nowTs,
                        emailId,
                        safeWorkerId
                );
                if (updated == 1) {
                    log.warn("Email outbox id={} failed on attempt {}/{}; scheduled retry at {}",
                            emailId, attempts, maxAttempts, nextRunAt);
                    return true;
                }
            }
            log.warn("markFailedOrDeadLetter affected 0 rows for email_outbox id={} workerId={} (lease expired, reclaimed, or owned by another worker)",
                    emailId, safeWorkerId);
            return false;
        });
        return Boolean.TRUE.equals(updatedRow);
    }

    private Instant computeNextRunAt(Instant now, int attempts) {
        long baseMs = Math.max(100L, mailProperties.getBaseBackoffSeconds() * 1000L);
        long maxMs = Math.max(baseMs, mailProperties.getMaxBackoffSeconds() * 1000L);
        int exp = Math.min(Math.max(attempts - 1, 0), 10);
        long delayMs = Math.min(baseMs * (1L << exp), maxMs);
        long jitterBound = Math.max(1L, delayMs / 4L);
        long jitterMs = ThreadLocalRandom.current().nextLong(0L, jitterBound);
        return now.plusMillis(Math.min(delayMs + jitterMs, maxMs));
    }

    private Optional<EmailOutbox> findByKey(UUID tenantId, String idempotencyKey) {
        List<EmailOutbox> rows = jdbcTemplate.query(SELECT_BY_KEY_SQL, ROW_MAPPER, tenantId, idempotencyKey);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    private static EmailOutbox mapRow(ResultSet rs, int rowNum) throws SQLException {
        return EmailOutbox.builder()
                .id(rs.getObject("id", UUID.class))
                .tenantId(rs.getObject("tenant_id", UUID.class))
                .idempotencyKey(rs.getString("idempotency_key"))
                .recipientEmail(rs.getString("recipient_email"))
                .subject(rs.getString("subject"))
                .bodyHtml(rs.getString("body_html"))
                .invoiceId(rs.getObject("invoice_id", UUID.class))
                .invoiceSnapshotJson(rs.getString("invoice_snapshot_json"))
                .attachmentFilename(rs.getString("attachment_filename"))
                .status(EmailStatus.valueOf(rs.getString("status")))
                .attempts(rs.getInt("attempts"))
                .maxAttempts(rs.getInt("max_attempts"))
                .lockedBy(rs.getString("locked_by"))
                .lockedUntil(toInstant(rs.getTimestamp("locked_until")))
                .nextRunAt(toInstant(rs.getTimestamp("next_run_at")))
                .lastError(rs.getString("last_error"))
                .createdAt(toInstant(rs.getTimestamp("created_at")))
                .updatedAt(toInstant(rs.getTimestamp("updated_at")))
                .build();
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }

    static String sanitizeError(String raw) {
        if (raw == null || raw.isBlank()) {
            return "Email dispatch failed";
        }
        String cleaned = raw.replaceAll("[\\r\\n\\t]+", " ").trim();
        return truncate(cleaned, MAX_ERROR_LENGTH);
    }

    private static String requireWorkerId(String workerId) {
        if (workerId == null || workerId.isBlank()) {
            throw new IllegalArgumentException("workerId must not be blank");
        }
        return truncate(workerId, 64);
    }

    private static String truncate(String value, int maxLen) {
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }
}
