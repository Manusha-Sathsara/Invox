package com.invox.invoice.service;

import com.invox.security.TenantContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

@Slf4j
@Service
public class InvoiceSequenceService {

    private static final UUID NIL_TENANT = new UUID(0L, 0L);
    private static final Pattern PREFIX_PATTERN = Pattern.compile("^[A-Z0-9]{1,12}$");
    private static final int H2_MAX_RETRIES = 16;

    private static final String PG_INSERT_SQL =
            "INSERT INTO invoice.tenant_invoice_sequences (tenant_id, seq_year, next_val) "
                    + "VALUES (?, ?, 1) ON CONFLICT (tenant_id, seq_year) DO NOTHING";

    private static final String PG_INCREMENT_SQL =
            "UPDATE invoice.tenant_invoice_sequences SET next_val = next_val + 1 "
                    + "WHERE tenant_id = ? AND seq_year = ? RETURNING next_val - 1";

    private static final String H2_SELECT_FOR_UPDATE_SQL =
            "SELECT next_val FROM invoice.tenant_invoice_sequences "
                    + "WHERE tenant_id = ? AND seq_year = ? FOR UPDATE";

    private static final String H2_INSERT_SQL =
            "INSERT INTO invoice.tenant_invoice_sequences (tenant_id, seq_year, next_val) VALUES (?, ?, 1)";

    private static final String H2_UPDATE_SQL =
            "UPDATE invoice.tenant_invoice_sequences SET next_val = ? WHERE tenant_id = ? AND seq_year = ?";

    private final JdbcTemplate jdbcTemplate;
    private final String prefix;
    private volatile Boolean postgres;

    public InvoiceSequenceService(
            JdbcTemplate jdbcTemplate,
            @Value("${invox.invoice.number-prefix:INV}") String rawPrefix
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.prefix = sanitizePrefix(rawPrefix);
    }

    /**
     * Allocates the next gap-free sequential invoice number within the caller's active transaction.
     * Rolling back the enclosing transaction rolls back the sequence increment as well.
     */
    public String nextInvoiceNumber(int year) {
        UUID tenantId = requireTenantId();
        long value = isPostgres() ? nextValuePostgres(tenantId, year) : nextValueH2(tenantId, year);
        return String.format("%s-%d-%04d", prefix, year, value);
    }

    private long nextValuePostgres(UUID tenantId, int year) {
        jdbcTemplate.update(PG_INSERT_SQL, tenantId, year);
        Long allocated = jdbcTemplate.queryForObject(PG_INCREMENT_SQL, Long.class, tenantId, year);
        if (allocated == null) {
            throw new IllegalStateException("Failed to allocate invoice sequence value for year " + year);
        }
        return allocated;
    }

    private long nextValueH2(UUID tenantId, int year) {
        Long allocated = jdbcTemplate.execute((Connection conn) -> {
            for (int attempt = 0; attempt < H2_MAX_RETRIES; attempt++) {
                Long current = selectForUpdate(conn, tenantId, year);
                if (current != null) {
                    try (PreparedStatement update = conn.prepareStatement(H2_UPDATE_SQL)) {
                        update.setLong(1, current + 1L);
                        update.setObject(2, tenantId);
                        update.setInt(3, year);
                        update.executeUpdate();
                    }
                    return current;
                }

                Savepoint savepoint = conn.setSavepoint("inv_seq_init_" + attempt);
                try (PreparedStatement insert = conn.prepareStatement(H2_INSERT_SQL)) {
                    insert.setObject(1, tenantId);
                    insert.setInt(2, year);
                    insert.executeUpdate();
                    conn.releaseSavepoint(savepoint);
                } catch (SQLException ex) {
                    conn.rollback(savepoint);
                    conn.releaseSavepoint(savepoint);
                    if (!isUniqueViolation(ex)) {
                        throw ex;
                    }
                    // Another concurrent transaction initialized the row; loop to SELECT ... FOR UPDATE.
                }
            }
            throw new DataIntegrityViolationException("Failed to allocate invoice sequence after retries");
        });
        if (allocated == null) {
            throw new IllegalStateException("Failed to allocate invoice sequence value for year " + year);
        }
        return allocated;
    }

    private static Long selectForUpdate(Connection conn, UUID tenantId, int year) throws SQLException {
        try (PreparedStatement select = conn.prepareStatement(H2_SELECT_FOR_UPDATE_SQL)) {
            select.setObject(1, tenantId);
            select.setInt(2, year);
            try (ResultSet rs = select.executeQuery()) {
                return rs.next() ? rs.getLong(1) : null;
            }
        }
    }

    private static boolean isUniqueViolation(SQLException ex) {
        String state = ex.getSQLState();
        return "23505".equals(state) || "23001".equals(state) || ex.getErrorCode() == 23505;
    }

    private boolean isPostgres() {
        Boolean cached = this.postgres;
        if (cached != null) {
            return cached;
        }
        synchronized (this) {
            if (this.postgres == null) {
                DataSource ds = jdbcTemplate.getDataSource();
                if (ds == null) {
                    throw new IllegalStateException("DataSource is not configured");
                }
                try (Connection conn = ds.getConnection()) {
                    String product = conn.getMetaData().getDatabaseProductName();
                    this.postgres = product != null && product.toLowerCase(Locale.ROOT).contains("postgresql");
                    log.debug("InvoiceSequenceService detected database product='{}', postgres={}", product, this.postgres);
                } catch (SQLException ex) {
                    throw new IllegalStateException("Failed to detect database product name", ex);
                }
            }
            return this.postgres;
        }
    }

    private static UUID requireTenantId() {
        UUID tenantId = TenantContext.getTenantId();
        if (tenantId == null || NIL_TENANT.equals(tenantId)) {
            throw new IllegalStateException("TenantContext not set");
        }
        return tenantId;
    }

    static String sanitizePrefix(String rawPrefix) {
        if (rawPrefix == null || rawPrefix.isBlank()) {
            return "INV";
        }
        String candidate = rawPrefix.trim().toUpperCase(Locale.ROOT);
        if (!PREFIX_PATTERN.matcher(candidate).matches()) {
            throw new IllegalArgumentException("Invoice number prefix must match [A-Z0-9]{1,12}");
        }
        return candidate;
    }
}
