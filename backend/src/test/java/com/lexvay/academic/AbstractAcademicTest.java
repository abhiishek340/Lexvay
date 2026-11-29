package com.lexvay.academic;

import static com.lexvay.common.TestCsrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.lexvay.audit.AuditRepository;
import com.lexvay.common.AbstractDatabaseTest;
import com.lexvay.common.TenantContext;
import com.lexvay.common.TestTenants;
import com.lexvay.job.JobRunner;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * A tenant, a drop root, a key for the loopback SFTP server and helpers that drive the API and read the tables it hides.
 * The drop root and the key are shared by every academic test: each test works in a folder of its own.
 */
abstract class AbstractAcademicTest extends AbstractDatabaseTest {

    static final String KEY_VARIABLE = AcademicTestFiles.KEY_VARIABLE;
    static final Path DROP_ROOT = AcademicTestFiles.DROP_ROOT;
    static final KeyPair CLIENT_KEY = AcademicTestFiles.CLIENT_KEY;

    @Autowired protected MockMvcTester mvc;
    @Autowired protected TestTenants tenants;
    @Autowired protected ObjectMapper json;
    @Autowired protected JobRunner runner;
    @Autowired protected JdbcClient jdbc;
    @Autowired protected AuditRepository audit;

    protected TestTenants.TenantWithUsers t;

    @BeforeEach
    void academicSetUp() {
        t = tenants.create("academic");
    }

    /** A new folder in the drop folder of the test's organisation: {@code <root>/<tenant id>/<name>}. */
    protected Path newFolder() {
        try {
            return Files.createDirectory(Files.createDirectories(DROP_ROOT.resolve(t.tenantId().toString())).resolve(UUID.randomUUID().toString()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    protected MvcTestResult post(String uri, Object body) {
        var request = mvc.post().uri(uri).with(user(t.admin())).with(csrf());
        return body == null ? request.exchange()
                : request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)).exchange();
    }

    protected JsonNode read(MvcTestResult result) {
        return json.readTree(result.getResponse().getContentAsByteArray());
    }

    protected Map<String, Object> dropSource(String folder, int scheduleMinutes) {
        return Map.of("label", "Fictional registrar export", "kind", "DROP_FOLDER", "scheduleMinutes", scheduleMinutes, "dropPath", folder);
    }

    /** A drop-folder source on a folder under the drop root that the test owns; its id. */
    protected UUID createDropSource(Path folder) {
        var result = post("/api/v1/academic-sources", dropSource(folder.getFileName().toString(), 60));
        assertThat(result).hasStatus(201);
        return UUID.fromString(read(result).get("id").asString());
    }

    protected Map<String, Object> sftpSource(LoopbackSftpServer server, String fingerprint) {
        return Map.of("label", "Fictional SFTP export", "kind", "SFTP", "scheduleMinutes", 60, "host", "127.0.0.1",
                "port", server.port(), "user", LoopbackSftpServer.USER, "remoteDirectory", "/export",
                "hostKeyFingerprint", fingerprint, "privateKeyEnv", KEY_VARIABLE);
    }

    protected UUID createSftpSource(LoopbackSftpServer server, String fingerprint) {
        var result = post("/api/v1/academic-sources", sftpSource(server, fingerprint));
        assertThat(result).hasStatus(201);
        return UUID.fromString(read(result).get("id").asString());
    }

    /** Asks for a sync through the API and runs the queued jobs; the newest report of the source, or null when there is none. */
    protected JsonNode sync(UUID sourceId) {
        assertThat(post("/api/v1/academic-sources/" + sourceId + "/sync", null)).hasStatus(202);
        runner.runPending();
        var syncs = read(mvc.get().uri("/api/v1/academic-sources/" + sourceId + "/syncs").with(user(t.admin())).exchange());
        return syncs.isEmpty() ? null : syncs.get(0);
    }

    protected JsonNode source(UUID sourceId) {
        for (JsonNode source : read(mvc.get().uri("/api/v1/academic-sources").with(user(t.admin())).exchange())) {
            if (source.get("id").asString().equals(sourceId.toString())) {
                return source;
            }
        }
        throw new AssertionError("source not listed");
    }

    protected <T> T inTenant(Supplier<T> action) {
        return TenantContext.runAs(t.tenantId(), action);
    }

    protected long count(String table) {
        return inTenant(() -> jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single());
    }

    protected long count(String table, String where, Object... params) {
        return inTenant(() -> {
            var spec = jdbc.sql("SELECT count(*) FROM " + table + " WHERE " + where);
            for (int i = 0; i < params.length; i++) {
                spec = spec.param(params[i]);
            }
            return spec.query(Long.class).single();
        });
    }

    protected List<String> actions(UUID entityId) {
        return inTenant(() -> audit.forEntity(entityId)).stream().map(e -> e.action()).toList();
    }
}
