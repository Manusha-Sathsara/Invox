package com.invox.notification.queue;

import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.util.Locale;

/**
 * Detects whether the active Spring-managed datasource is PostgreSQL or H2 by reusing the
 * current transactional connection via {@link JdbcTemplate#execute} so cold-start concurrent
 * operations never block acquiring a second pool connection.
 */
@Slf4j
@Component
public class DatabaseDialectDetector {

    private final JdbcTemplate jdbcTemplate;
    private volatile Boolean postgres;

    public DatabaseDialectDetector(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public boolean isPostgres() {
        Boolean cached = this.postgres;
        if (cached != null) {
            return cached;
        }
        synchronized (this) {
            if (this.postgres == null) {
                String product = jdbcTemplate.execute(
                        (Connection conn) -> conn.getMetaData().getDatabaseProductName()
                );
                this.postgres = product != null && product.toLowerCase(Locale.ROOT).contains("postgresql");
                log.debug("DatabaseDialectDetector detected product='{}', postgres={}", product, this.postgres);
            }
            return this.postgres;
        }
    }
}
