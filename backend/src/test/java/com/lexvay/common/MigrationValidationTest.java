package com.lexvay.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * What the service's start-up check accepts and refuses (SEC-5, D-792): it validates with the configuration of the running
 * service, as the application role, against a scratch database that the migration step has just migrated. A database that
 * is ahead of the jar is accepted; one that lacks a migration of the jar is not, and the service would not start.
 */
class MigrationValidationTest extends AbstractDatabaseTest {

    private static final String SCRATCH = "lexvay_validation_scratch";

    @Autowired Flyway flyway;

    private static String scratchUrl() {
        return "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/" + SCRATCH;
    }

    private static void administer(String sql) throws SQLException {
        try (Connection connection = DriverManager.getConnection(jdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static void asOwner(String sql) throws SQLException {
        try (Connection connection = DriverManager.getConnection(scratchUrl(), OWNER_USER, OWNER_PASSWORD);
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    @Test
    void aDatabaseAheadOfTheJarIsAcceptedAndOneBehindItIsNot() throws Exception {
        administer("DROP DATABASE IF EXISTS " + SCRATCH);
        administer("CREATE DATABASE " + SCRATCH + " OWNER " + OWNER_USER);
        try {
            DatabaseMigration.migrate(scratchUrl(), OWNER_USER, OWNER_PASSWORD, APP_USER);
            asOwner("GRANT USAGE ON SCHEMA public TO " + APP_USER);
            asOwner("GRANT SELECT ON flyway_schema_history TO " + APP_USER);
            Flyway service = Flyway.configure().configuration(flyway.getConfiguration()).dataSource(scratchUrl(), APP_USER, APP_PASSWORD).load();

            service.validate();

            asOwner("INSERT INTO flyway_schema_history (installed_rank, version, description, type, script, checksum, installed_by, execution_time, success) "
                    + "SELECT max(installed_rank) + 1, '99999', 'a later release', 'SQL', 'V99999__a_later_release.sql', 1, current_user, 1, true "
                    + "FROM flyway_schema_history");
            service.validate();

            asOwner("DELETE FROM flyway_schema_history WHERE version = '99999'");
            asOwner("DELETE FROM flyway_schema_history WHERE installed_rank = (SELECT max(installed_rank) FROM flyway_schema_history)");
            assertThatThrownBy(service::validate).isInstanceOf(FlywayException.class).hasMessageContaining("not applied");
        } finally {
            administer("DROP DATABASE IF EXISTS " + SCRATCH + " WITH (FORCE)");
        }
    }

    @Test
    void theServiceReadsTheHistoryAndCannotWriteIt() throws Exception {
        try (Connection connection = DriverManager.getConnection(jdbcUrl(), APP_USER, APP_PASSWORD); Statement statement = connection.createStatement()) {
            assertThat(statement.executeQuery("SELECT count(*) FROM flyway_schema_history").next()).isTrue();
            assertThatThrownBy(() -> statement.execute("DELETE FROM flyway_schema_history")).isInstanceOf(SQLException.class)
                    .hasMessageContaining("permission denied");
        }
    }
}
