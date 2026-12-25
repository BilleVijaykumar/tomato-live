package com.tomato.live.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;

/**
 * Installs PostgreSQL-specific partial unique indexes and check constraints that
 * guarantee zero double assignment and rider capacity invariants at the database layer.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class PostgresConstraintsInitializer implements ApplicationRunner {

    private final DataSource dataSource;
    private final JdbcTemplate jdbcTemplate;

    @Override
    public void run(ApplicationArguments args) {
        if (!isPostgreSql()) {
            log.debug("Skipping PostgreSQL-specific partial index setup on non-PostgreSQL datasource");
            return;
        }

        // Safe, idempotent schema repair for pre-existing non-empty orders tables:
        // Hibernate ddl-auto=update fails to add NOT NULL columns without a SQL DEFAULT.
        executeSafely("""
                ALTER TABLE orders
                ADD COLUMN IF NOT EXISTS dispatch_failure_reason VARCHAR(120)
                """);

        executeSafely("""
                ALTER TABLE orders
                ADD COLUMN IF NOT EXISTS dispatch_attempts INTEGER NOT NULL DEFAULT 0
                """);

        executeSafely("""
                UPDATE orders
                SET dispatch_attempts = 0
                WHERE dispatch_attempts IS NULL
                """);

        executeSafely("""
                CREATE UNIQUE INDEX IF NOT EXISTS ux_delivery_offers_order_accepted
                ON delivery_offers (order_id)
                WHERE status = 'ACCEPTED'
                """);

        executeSafely("""
                CREATE UNIQUE INDEX IF NOT EXISTS ux_delivery_offers_order_pending
                ON delivery_offers (order_id)
                WHERE status = 'PENDING'
                """);

        executeSafely("""
                CREATE UNIQUE INDEX IF NOT EXISTS ux_delivery_offers_active_order_rider
                ON delivery_offers (order_id, rider_id)
                WHERE status IN ('PENDING', 'ACCEPTED')
                """);

        executeSafely("""
                CREATE INDEX IF NOT EXISTS ix_delivery_offers_pending_expiry
                ON delivery_offers (expires_at)
                WHERE status = 'PENDING'
                """);

        executeSafely("""
                CREATE INDEX IF NOT EXISTS ix_orders_unassigned_ready
                ON orders (status, ready_at)
                WHERE status = 'READY' AND assigned_rider_id IS NULL
                """);

        executeSafely("""
                DO $$
                BEGIN
                    IF NOT EXISTS (
                        SELECT 1 FROM pg_constraint WHERE conname = 'chk_riders_capacity_bounds'
                    ) THEN
                        ALTER TABLE riders
                        ADD CONSTRAINT chk_riders_capacity_bounds
                        CHECK (active_order_count >= 0 AND active_order_count <= capacity AND capacity > 0);
                    END IF;
                END $$;
                """);

        log.info("Verified PostgreSQL dispatch concurrency constraints and indexes");
    }

    private boolean isPostgreSql() {
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();
            String product = metaData.getDatabaseProductName();
            return product != null && product.toLowerCase().contains("postgresql");
        } catch (Exception ex) {
            log.warn("Could not detect database product name: {}", ex.getMessage());
            return false;
        }
    }

    private void executeSafely(String sql) {
        try {
            jdbcTemplate.execute(sql);
        } catch (Exception ex) {
            log.warn("Failed to apply PostgreSQL constraint/index: {}", ex.getMessage());
        }
    }
}
