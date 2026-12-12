package com.operationspilot.migration;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ProductionMigrationTest {

    @Test
    void productionRepeatableSeedSafetyMigrationRunsAfterCommonVersions() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:prod_migration_" + UUID.randomUUID().toString().replace("-", "")
                        + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
                "sa",
                ""
        );
        Flyway flyway = Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration", "classpath:db/migration-prod")
                .load();
        flyway.migrate();

        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        assertThat(jdbc.queryForObject(
                "SELECT enabled FROM users WHERE email = ?", Boolean.class, "seller@stockflow.com"))
                .isFalse();
        assertThat(jdbc.queryForObject(
                "SELECT status FROM users WHERE email = ?", String.class, "seller@stockflow.com"))
                .isEqualTo("INACTIVE");
        assertThat(jdbc.queryForObject(
                "SELECT active FROM products WHERE title = ?", Boolean.class, "Noise Cancelling Headphones Pro"))
                .isFalse();
        assertThat(jdbc.queryForObject(
                "SELECT on_hand FROM inventory WHERE sku = ?", Integer.class, "SKU-AUDIO-PRO-BLK"))
                .isZero();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE script = ? AND success = TRUE",
                Integer.class,
                "R__disable_demo_commerce_accounts.sql"))
                .isEqualTo(1);
    }
}
