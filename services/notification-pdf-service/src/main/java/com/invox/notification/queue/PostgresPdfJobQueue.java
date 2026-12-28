package com.invox.notification.queue;

import com.invox.notification.config.PdfQueueProperties;
import com.invox.notification.entity.PdfJob;
import com.invox.notification.entity.PdfJobStatus;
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
 * PostgreSQL {@code FOR UPDATE SKIP LOCKED} implementation of {@link PdfJobQueue} with an H2
 * synchronized fallback honoring identical status, backoff, lease, and noisy-neighbor fairness
 * semantics for offline tests.
 */
@Slf4j
@Repository
public class PostgresPdfJobQueue implements PdfJobQueue {

    private static final UUID NIL_TENANT = new UUID(0L, 0L);
    private static final int MAX_ERROR_LENGTH = 1000;
    private static final int MAX_ENQUEUE_RETRIES = 3;

    private static final String SELECT_COLUMNS =
            "id, tenant_id, invoice_id, invoice_version, invoice_snapshot_json, status, "
                    + "attempts, max_attempts, locked_by, locked_until, next_run_at, artifact_key, "
                    + "etag, size_bytes, last_error, requested_by_sub, created_at, updated_at";

    private static final String SELECT_BY_KEY_SQL =
            "SELECT " + SELECT_COLUMNS + " FROM notification.pdf_jobs "
                    + "WHERE tenant_id = ? AND invoice_id = ? AND invoice_version = ?";

    private static final String SELECT_BY_ID_AND_TENANT_SQL =
            "SELECT " + SELECT_COLUMNS + " FROM notification.pdf_jobs "
                    + "WHERE id = ? AND tenant_id = ?";

    private static final String RESET_READY_TO_PENDING_SQL =
            "UPDATE notification.pdf_jobs "
                    + "SET status = 'PENDING', attempts = 0, locked_by = NULL, locked_until = NULL, "
                    + "next_run_at = ?, artifact_key = NULL, etag = NULL, size_bytes = NULL, "
                    + "last_error = NULL, invoice_snapshot_json = ?, updated_at = ? "
                    + "WHERE id = ? AND tenant_id = ? AND status = 'READY'";

    private static final String INSERT_H2_SQL =
            "INSERT INTO notification.pdf_jobs (" + SELECT_COLUMNS + ") "
                    + "VALUES (?, ?, ?, ?, ?, ?, 0, ?, NULL, NULL, ?, NULL, NULL, NULL, NULL, ?, ?, ?)";

    private static final String INSERT_PG_SQL =
            "INSERT INTO notification.pdf_jobs (" + SELECT_COLUMNS + ") "
                    + "VALUES (?, ?, ?, ?, ?, ?, 0, ?, NULL, NULL, ?, NULL, NULL, NULL, NULL, ?, ?, ?) "
                    + "ON CONFLICT (tenant_id, invoice_id, invoice_version) DO NOTHING";

    private static final String ACTIVE_BY_TENANT_SQL =
            "SELECT tenant_id, COUNT(*) AS cnt FROM notification.pdf_jobs "
                    + "WHERE status = 'PROCESSING' GROUP BY tenant_id";

    private static final String CLAIM_UPDATE_SQL =
            "UPDATE notification.pdf_jobs "
                    + "SET status = 'PROCESSING', locked_by = ?, locked_until = ?, "
                    + "attempts = attempts + 1, updated_at = ? "
                    + "WHERE id = ? AND status IN ('PENDING', 'FAILED')";

    private static final String RECLAIM_TO_PENDING_SQL =
            "UPDATE notification.pdf_jobs "
                    + "SET status = 'PENDING', locked_by = NULL, locked_until = NULL, "
                    + "next_run_at = ?, last_error = COALESCE(last_error, 'Worker lease expired; reclaimed'), "
                    + "updated_at = ? "
                    + "WHERE status = 'PROCESSING' AND locked_until <= ? AND attempts < max_attempts";

    private static final String RECLAIM_TO_DLQ_SQL =
            "UPDATE notification.pdf_jobs "
                    + "SET status = 'DEAD_LETTER', locked_by = NULL, locked_until = NULL, "
                    + "last_error = 'Worker lease expired after max attempts', updated_at = ? "
                    + "WHERE status = 'PROCESSING' AND locked_until <= ? AND attempts >= max_attempts";

    private static final String MARK_READY_SQL =
            "UPDATE notification.pdf_jobs "
                    + "SET status = 'READY', artifact_key = ?, etag = ?, size_bytes = ?, "
                    + "locked_by = NULL, locked_until = NULL, last_error = NULL, updated_at = ? "
                    + "WHERE id = ? AND status = 'PROCESSING' AND locked_by = ?";

    private static final String SELECT_ATTEMPTS_SQL =
            "SELECT attempts, max_attempts FROM notification.pdf_jobs "
                    + "WHERE id = ? AND status = 'PROCESSING' AND locked_by = ?";

    private static final String MARK_FAILED_SQL =
            "UPDATE notification.pdf_jobs "
                    + "SET status = 'FAILED', locked_by = NULL, locked_until = NULL, "
                    + "next_run_at = ?, last_error = ?, updated_at = ? "
                    + "WHERE id = ? AND status = 'PROCESSING' AND locked_by = ?";

    private static final String MARK_DEAD_LETTER_SQL =
            "UPDATE notification.pdf_jobs "
                    + "SET status = 'DEAD_LETTER', locked_by = NULL, locked_until = NULL, "
                    + "last_error = ?, updated_at = ? "
                    + "WHERE id = ? AND status = 'PROCESSING' AND locked_by = ?";

    private static final RowMapper<PdfJob> ROW_MAPPER = PostgresPdfJobQueue::mapRow;

    private final JdbcTemplate jdbcTemplate;
    private final DatabaseDialectDetector dialectDetector;
    private final PdfQueueProperties properties;
    private final TransactionTemplate requiresNewTx;
    private final TransactionTemplate txTemplate;
    private final Object h2ClaimLock = new Object();

    public PostgresPdfJobQueue(
            JdbcTemplate jdbcTemplate,
            DatabaseDialectDetector dialectDetector,
            PdfQueueProperties properties,
            PlatformTransactionManager transactionManager
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.dialectDetector = dialectDetector;
        this.properties = properties;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.txTemplate = new TransactionTemplate(transactionManager);
    }

    @Override
    public PdfJob enqueue(
            UUID tenantId,
            UUID invoiceId,
            long invoiceVersion,
            String snapshotJson,
            String requestedBySub
    ) {
        requireNonNilTenant(tenantId);
        if (invoiceId == null) {
            throw new IllegalArgumentException("invoiceId must not be null");
        }
        if (invoiceVersion < 0L) {
            throw new IllegalArgumentException("invoiceVersion must be non-negative");
        }
        if (snapshotJson == null || snapshotJson.isBlank()) {
            throw new IllegalArgumentException("snapshotJson must not be blank");
        }
        if (requestedBySub == null || requestedBySub.isBlank()) {
            throw new IllegalArgumentException("requestedBySub must not be blank");
        }

        Optional<PdfJob> existing = findByKey(tenantId, invoiceId, invoiceVersion);
        if (existing.isPresent()) {
            return existing.get();
        }

        // Truncate to microseconds so H2/PostgreSQL TIMESTAMPTZ never rounds next_run_at ahead of an immediate claim.
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        int maxAttempts = Math.max(1, properties.getMaxAttempts());
        boolean postgres = dialectDetector.isPostgres();

        for (int attempt = 0; attempt < MAX_ENQUEUE_RETRIES; attempt++) {
            UUID jobId = UUID.randomUUID();
            if (postgres) {
                PdfJob result = requiresNewTx.execute(status -> {
                    jdbcTemplate.update(
                            INSERT_PG_SQL,
                            jobId,
                            tenantId,
                            invoiceId,
                            invoiceVersion,
                            snapshotJson,
                            PdfJobStatus.PENDING.name(),
                            maxAttempts,
                            Timestamp.from(now),
                            truncate(requestedBySub, 128),
                            Timestamp.from(now),
                            Timestamp.from(now)
                    );
                    return findByKey(tenantId, invoiceId, invoiceVersion).orElse(null);
                });
                if (result != null) {
                    return result;
                }
            } else {
                try {
                    PdfJob inserted = requiresNewTx.execute(status -> {
                        jdbcTemplate.update(
                                INSERT_H2_SQL,
                                jobId,
                                tenantId,
                                invoiceId,
                                invoiceVersion,
                                snapshotJson,
                                PdfJobStatus.PENDING.name(),
                                maxAttempts,
                                Timestamp.from(now),
                                truncate(requestedBySub, 128),
                                Timestamp.from(now),
                                Timestamp.from(now)
                        );
                        return findByKey(tenantId, invoiceId, invoiceVersion).orElseThrow();
                    });
                    if (inserted != null) {
                        return inserted;
                    }
                } catch (DataIntegrityViolationException ex) {
                    Optional<PdfJob> winner = findByKey(tenantId, invoiceId, invoiceVersion);
                    if (winner.isPresent()) {
                        return winner.get();
                    }
                }
            }
        }

        return findByKey(tenantId, invoiceId, invoiceVersion)
                .orElseThrow(() -> new IllegalStateException("Failed to enqueue or locate PDF job"));
    }

    @Override
    public PdfJob resetReadyToPending(UUID jobId, UUID tenantId, String snapshotJson) {
        requireNonNilTenant(tenantId);
        if (jobId == null) {
            throw new IllegalArgumentException("jobId must not be null");
        }
        if (snapshotJson == null || snapshotJson.isBlank()) {
            throw new IllegalArgumentException("snapshotJson must not be blank");
        }
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Timestamp nowTs = Timestamp.from(now);
        return txTemplate.execute(status -> {
            jdbcTemplate.update(RESET_READY_TO_PENDING_SQL, nowTs, snapshotJson, nowTs, jobId, tenantId);
            return findByIdAndTenant(jobId, tenantId)
                    .orElseThrow(() -> new IllegalStateException("PDF job not found after reset: " + jobId));
        });
    }

    @Override
    public List<PdfJob> claimNextBatch(String workerId, int maxBatch, int maxPerTenant, Duration leaseDuration) {
        if (workerId == null || workerId.isBlank()) {
            throw new IllegalArgumentException("workerId must not be blank");
        }
        if (maxBatch <= 0 || maxPerTenant <= 0) {
            return List.of();
        }
        Duration effectiveLease = (leaseDuration == null || leaseDuration.isZero() || leaseDuration.isNegative())
                ? Duration.ofSeconds(Math.max(1L, properties.getLeaseSeconds()))
                : leaseDuration;
        String safeWorkerId = truncate(workerId, 64);

        if (dialectDetector.isPostgres()) {
            return txTemplate.execute(status -> claimBatchInternal(safeWorkerId, maxBatch, maxPerTenant, effectiveLease, true));
        }
        // Hold the JVM lock across commit so concurrent H2 claimers never read stale PROCESSING counts.
        synchronized (h2ClaimLock) {
            return txTemplate.execute(status -> claimBatchInternal(safeWorkerId, maxBatch, maxPerTenant, effectiveLease, false));
        }
    }

    private List<PdfJob> claimBatchInternal(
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

        List<PdfJob> claimed = new ArrayList<>(maxBatch);
        int windowSize = Math.max(maxBatch * 10, 50);

        while (claimed.size() < maxBatch) {
            List<PdfJob> candidates = fetchCandidates(nowTs, fullTenants, windowSize, postgres);
            if (candidates.isEmpty()) {
                break;
            }
            boolean progressed = false;
            for (PdfJob candidate : candidates) {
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
                    candidate.setStatus(PdfJobStatus.PROCESSING);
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

    private List<PdfJob> fetchCandidates(Timestamp nowTs, Set<UUID> excludedTenants, int limit, boolean postgres) {
        StringBuilder sql = new StringBuilder();
        List<Object> params = new ArrayList<>();
        sql.append("SELECT ").append(SELECT_COLUMNS)
                .append(" FROM notification.pdf_jobs ")
                .append("WHERE status IN ('PENDING', 'FAILED') AND next_run_at <= ? ");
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
            log.warn("Reclaimed {} expired PDF job lease(s)", reclaimed);
        }
        return reclaimed;
    }

    @Override
    public boolean markReady(UUID jobId, String workerId, String artifactKey, String etag, long sizeBytes) {
        String safeWorkerId = requireWorkerId(workerId);
        Timestamp nowTs = Timestamp.from(Instant.now().truncatedTo(ChronoUnit.MICROS));
        int updated = jdbcTemplate.update(MARK_READY_SQL, artifactKey, etag, sizeBytes, nowTs, jobId, safeWorkerId);
        if (updated == 0) {
            log.warn("markReady affected 0 rows for pdf_job id={} workerId={} (lease expired, reclaimed, or owned by another worker)",
                    jobId, safeWorkerId);
            return false;
        }
        return true;
    }

    @Override
    public boolean markFailedOrDeadLetter(UUID jobId, String workerId, String errorMessage, Instant now) {
        String safeWorkerId = requireWorkerId(workerId);
        String sanitized = sanitizeError(errorMessage);
        Instant truncatedNow = now.truncatedTo(ChronoUnit.MICROS);
        Timestamp nowTs = Timestamp.from(truncatedNow);
        String selectSql = dialectDetector.isPostgres() ? SELECT_ATTEMPTS_SQL + " FOR UPDATE" : SELECT_ATTEMPTS_SQL;

        Boolean updatedRow = txTemplate.execute(status -> {
            List<int[]> rows = jdbcTemplate.query(
                    selectSql,
                    (rs, rowNum) -> new int[]{rs.getInt("attempts"), rs.getInt("max_attempts")},
                    jobId,
                    safeWorkerId
            );
            if (rows.isEmpty()) {
                log.warn("markFailedOrDeadLetter affected 0 rows for pdf_job id={} workerId={} (lease expired, reclaimed, or owned by another worker)",
                        jobId, safeWorkerId);
                return false;
            }
            int attempts = rows.get(0)[0];
            int maxAttempts = rows.get(0)[1];
            if (attempts >= maxAttempts) {
                int updated = jdbcTemplate.update(MARK_DEAD_LETTER_SQL, sanitized, nowTs, jobId, safeWorkerId);
                if (updated == 1) {
                    log.error("PDF job id={} moved to DEAD_LETTER after {} attempts: {}", jobId, attempts, sanitized);
                    return true;
                }
            } else {
                Instant nextRunAt = computeNextRunAt(truncatedNow, attempts);
                int updated = jdbcTemplate.update(
                        MARK_FAILED_SQL,
                        Timestamp.from(nextRunAt),
                        sanitized,
                        nowTs,
                        jobId,
                        safeWorkerId
                );
                if (updated == 1) {
                    log.warn("PDF job id={} failed on attempt {}/{}; scheduled retry at {}",
                            jobId, attempts, maxAttempts, nextRunAt);
                    return true;
                }
            }
            log.warn("markFailedOrDeadLetter affected 0 rows for pdf_job id={} workerId={} (lease expired, reclaimed, or owned by another worker)",
                    jobId, safeWorkerId);
            return false;
        });
        return Boolean.TRUE.equals(updatedRow);
    }

    private Instant computeNextRunAt(Instant now, int attempts) {
        long baseMs = Math.max(100L, properties.getBaseBackoffSeconds() * 1000L);
        long maxMs = Math.max(baseMs, properties.getMaxBackoffSeconds() * 1000L);
        int exp = Math.min(Math.max(attempts - 1, 0), 10);
        long delayMs = Math.min(baseMs * (1L << exp), maxMs);
        long jitterBound = Math.max(1L, delayMs / 4L);
        long jitterMs = ThreadLocalRandom.current().nextLong(0L, jitterBound);
        return now.plusMillis(Math.min(delayMs + jitterMs, maxMs));
    }

    private Optional<PdfJob> findByKey(UUID tenantId, UUID invoiceId, long invoiceVersion) {
        List<PdfJob> rows = jdbcTemplate.query(SELECT_BY_KEY_SQL, ROW_MAPPER, tenantId, invoiceId, invoiceVersion);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    private Optional<PdfJob> findByIdAndTenant(UUID jobId, UUID tenantId) {
        List<PdfJob> rows = jdbcTemplate.query(SELECT_BY_ID_AND_TENANT_SQL, ROW_MAPPER, jobId, tenantId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    private static String requireWorkerId(String workerId) {
        if (workerId == null || workerId.isBlank()) {
            throw new IllegalArgumentException("workerId must not be blank");
        }
        return truncate(workerId, 64);
    }

    private static PdfJob mapRow(ResultSet rs, int rowNum) throws SQLException {
        return PdfJob.builder()
                .id(rs.getObject("id", UUID.class))
                .tenantId(rs.getObject("tenant_id", UUID.class))
                .invoiceId(rs.getObject("invoice_id", UUID.class))
                .invoiceVersion(rs.getLong("invoice_version"))
                .invoiceSnapshotJson(rs.getString("invoice_snapshot_json"))
                .status(PdfJobStatus.valueOf(rs.getString("status")))
                .attempts(rs.getInt("attempts"))
                .maxAttempts(rs.getInt("max_attempts"))
                .lockedBy(rs.getString("locked_by"))
                .lockedUntil(toInstant(rs.getTimestamp("locked_until")))
                .nextRunAt(toInstant(rs.getTimestamp("next_run_at")))
                .artifactKey(rs.getString("artifact_key"))
                .etag(rs.getString("etag"))
                .sizeBytes(rs.getObject("size_bytes", Long.class))
                .lastError(rs.getString("last_error"))
                .requestedBySub(rs.getString("requested_by_sub"))
                .createdAt(toInstant(rs.getTimestamp("created_at")))
                .updatedAt(toInstant(rs.getTimestamp("updated_at")))
                .build();
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }

    private static void requireNonNilTenant(UUID tenantId) {
        if (tenantId == null || NIL_TENANT.equals(tenantId)) {
            throw new IllegalArgumentException("Valid non-nil tenantId is required");
        }
    }

    static String sanitizeError(String raw) {
        if (raw == null || raw.isBlank()) {
            return "PDF rendering failed";
        }
        String cleaned = raw.replaceAll("[\\r\\n\\t]+", " ").trim();
        return truncate(cleaned, MAX_ERROR_LENGTH);
    }

    private static String truncate(String value, int maxLen) {
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }
}
