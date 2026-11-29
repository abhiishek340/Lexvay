package com.lexvay.common;

import java.util.Map;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;

/**
 * The only code that runs Flyway migrations, and so the only code that needs the schema owner's credentials (SEC-5, D-792).
 * It runs as {@code java -jar app.jar migrate}: the one-shot migration task of the deployment, and the step the local
 * scripts take before they start the service. The service itself never holds the owner's password; at start-up it only
 * checks that every migration has been applied ({@link FlywayValidationOnly}).
 */
public final class DatabaseMigration {

    /** The argument that selects this mode in {@code LexvayApplication}. */
    public static final String COMMAND = "migrate";

    /** Where the migrations are; the service's {@code spring.flyway.locations} names the same folder. */
    private static final String LOCATIONS = "classpath:db/migration";

    private DatabaseMigration() {
    }

    /**
     * Applies every pending migration as {@code owner}. {@code appRole} is the service's database role, which the
     * migrations that grant or revoke privileges receive as the placeholder {@code app_role}.
     */
    public static MigrateResult migrate(String url, String owner, String ownerPassword, String appRole) {
        return Flyway.configure()
                .dataSource(url, owner, ownerPassword)
                .locations(LOCATIONS)
                .placeholders(Map.of("app_role", appRole))
                .load()
                .migrate();
    }

    /**
     * Reads the connection from the environment: {@code LEXVAY_DB_URL}, {@code LEXVAY_DB_OWNER_USER},
     * {@code LEXVAY_DB_OWNER_PASSWORD} and {@code LEXVAY_DB_APP_USER}. The defaults are the development ones of
     * {@code docker-compose.yml}; a deployment sets all four.
     */
    public static void migrateFromEnvironment() {
        MigrateResult result = migrate(
                env("LEXVAY_DB_URL", "jdbc:postgresql://localhost:5432/lexvay"),
                env("LEXVAY_DB_OWNER_USER", "lexvay_owner"),
                env("LEXVAY_DB_OWNER_PASSWORD", "lexvay-owner-dev"),
                env("LEXVAY_DB_APP_USER", "lexvay_app"));
        System.out.println("Migrations applied: " + result.migrationsExecuted + ", schema version now " + result.targetSchemaVersion);
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
