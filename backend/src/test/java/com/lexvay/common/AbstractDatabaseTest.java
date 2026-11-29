package com.lexvay.common;

import com.lexvay.academic.AcademicTestFiles;
import com.lexvay.document.FakeOcrEngine;
import com.lexvay.rule.source.FakeHostResolver;
import com.lexvay.rule.source.FakeHttpFetcher;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Base class for tests that need the real database. One PostgreSQL 18.7 container per test JVM
 * (DECISIONS.md D-032): Spring caches the application context across test classes, so the container
 * must outlive any single class. Testcontainers' Ryuk sidecar removes it when the JVM exits. The same
 * role script as docker compose runs inside the container, so tests connect as the application role
 * that cannot bypass row-level security. The migrations run once, as the owner, right after the container starts,
 * exactly as the migration step of a deployment does (SEC-5); the application contexts only validate them.
 *
 * <p>Rate limits are set so high that no test trips them by accident, and the minimum interval between two requests
 * to one host is zero so that rule source checks do not wait for each other; a test about the limiter or the throttle
 * overrides them with its own {@code @TestPropertySource}.
 */
@TestPropertySource(properties = {
        "lexvay.ratelimit.login-per-minute=100000",
        "lexvay.ratelimit.api-per-minute=100000",
        "lexvay.ratelimit.upload-per-minute=100000",
        "lexvay.rule-sources.min-host-interval-seconds=0",
        "lexvay.rule-sources.contact-url=https://example.invalid/lexvay-contact"})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Import({TestTenants.class, SchemaFixtures.class, DatabaseAccess.class, FakeOcrEngine.class, FakeHttpFetcher.class, FakeHostResolver.class})
public abstract class AbstractDatabaseTest {

    /** Off, like the production default, until a test enables it; reset before every test. */
    @Autowired protected FakeOcrEngine ocr;

    @BeforeEach
    void resetOcr() {
        ocr.reset();
    }

    protected static final String DB_NAME = "lexvay";
    protected static final String OWNER_USER = "lexvay_owner";
    protected static final String OWNER_PASSWORD = "lexvay-owner-test";
    protected static final String APP_USER = "lexvay_app";
    protected static final String APP_PASSWORD = "lexvay-app-test";

    protected static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7")
            .withEnv("LEXVAY_DB_NAME", DB_NAME)
            .withEnv("LEXVAY_DB_OWNER_USER", OWNER_USER)
            .withEnv("LEXVAY_DB_OWNER_PASSWORD", OWNER_PASSWORD)
            .withEnv("LEXVAY_DB_APP_USER", APP_USER)
            .withEnv("LEXVAY_DB_APP_PASSWORD", APP_PASSWORD)
            // Every distinct test configuration is a cached application context with a pool of its own; the server's default of
            // 100 connections is used up once a suite has about ten of them.
            .withCommand("postgres", "-c", "max_connections=300")
            .withCopyFileToContainer(
                    MountableFile.forHostPath(Path.of("..", "db", "initdb", "01-roles.sh"), 0755),
                    "/docker-entrypoint-initdb.d/01-roles.sh");

    static {
        POSTGRES.start();
        DatabaseMigration.migrate(jdbcUrl(), OWNER_USER, OWNER_PASSWORD, APP_USER);
    }

    protected static String jdbcUrl() {
        return "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/" + DB_NAME;
    }

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", AbstractDatabaseTest::jdbcUrl);
        registry.add("spring.datasource.username", () -> APP_USER);
        registry.add("spring.datasource.password", () -> APP_PASSWORD);
        registry.add("lexvay.jobs.polling-enabled", () -> "false");
        registry.add("lexvay.audit.sealing-enabled", () -> "false");
        registry.add("lexvay.rule-expiry.enabled", () -> "false");
        registry.add("lexvay.llm.rates", () -> "fake-llm=2.00:10.00");
        registry.add("lexvay.filestore.path", () -> FILE_STORE_DIR.toString());
        AcademicTestFiles.register(registry);
    }

    protected static final Path FILE_STORE_DIR = createTempDir();

    private static Path createTempDir() {
        try {
            return java.nio.file.Files.createTempDirectory("lexvay-files-");
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
