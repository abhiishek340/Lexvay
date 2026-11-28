package com.lexvay.academic;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;

/**
 * An export read from an SFTP account, against a server inside the test on the loopback interface (D-598): the pinned host
 * key, the key from a file, and what a refused login, a vanished server and a link in the export do to the sync. Fictional
 * data; no connection leaves the machine.
 */
class SftpSyncTest extends AbstractAcademicTest {

    static final String SYLLABUS = "Fictional. Prototype data. COUN 600 Professional Orientation. 3 credits.";

    @TempDir Path sftpRoot;
    LoopbackSftpServer server;
    Path exportDirectory;

    @BeforeEach
    void startServer() throws IOException {
        exportDirectory = Files.createDirectory(sftpRoot.resolve("export"));
        server = new LoopbackSftpServer(sftpRoot);
        server.authorize(CLIENT_KEY.getPublic());
    }

    @AfterEach
    void stopServer() throws IOException {
        server.close();
    }

    private ExportFolder export(UUID sourceId) {
        return new ExportFolder(exportDirectory, json, sourceId).program("P1", "Fictional counseling program")
                .course("C1", "P1", "COUN 600", "2026-27", "3", true)
                .document("D1", 1, "docs/coun600.txt", "SYLLABUS", "course", "C1", SYLLABUS);
    }

    @Test
    void anExportIsReadOverSftpWithThePinnedHostKeyAndAKeyFromAFile() {
        UUID sourceId = createSftpSource(server, server.fingerprint());
        export(sourceId).write();

        JsonNode sync = sync(sourceId);

        assertThat(sync.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(sync.get("report").get("counts").get("documentsStored").asInt()).isEqualTo(1);
        assertThat(count("program")).isEqualTo(1);
        assertThat(count("document")).isEqualTo(1);
        assertThat(server.authenticationAttempts()).isPositive();
        JsonNode source = source(sourceId);
        assertThat(source.get("kind").asString()).isEqualTo("SFTP");
        assertThat(source.get("connection").get("hostKeyFingerprint").asString()).isEqualTo(server.fingerprint());
        assertThat(source.toString()).as("the key never reaches the database or the API").doesNotContain("PRIVATE KEY");
    }

    @Test
    void aHostKeyThatIsNotThePinnedOneIsRefusedBeforeAnyCredentialIsOffered() {
        UUID sourceId = createSftpSource(server, LoopbackSftpServer.anotherFingerprint());
        export(sourceId).write();

        JsonNode sync = sync(sourceId);

        assertThat(sync.get("status").asString()).isEqualTo("FAILED");
        assertThat(sync.get("error").asString()).contains("is not the pinned one").contains(server.fingerprint());
        assertThat(server.authenticationAttempts()).as("the server was never asked to judge a login").isZero();
        assertThat(count("program")).isZero();
        assertThat(source(sourceId).get("health").get("consecutiveFailures").asInt()).isEqualTo(1);
    }

    @Test
    void aRevokedKeyIsAFailedSyncTheHealthShowsAndTheNextSyncRecovers() {
        UUID sourceId = createSftpSource(server, server.fingerprint());
        ExportFolder export = export(sourceId);
        export.write();
        assertThat(sync(sourceId).get("status").asString()).isEqualTo("COMPLETED");

        server.revokeAll();
        export.clear().exportId("export-2").generatedAt("2026-11-29T02:00:00Z").mode("DELTA")
                .course("C2", "P1", "COUN 650", "2026-27", "3", false).write();
        JsonNode failed = sync(sourceId);

        assertThat(failed.get("status").asString()).isEqualTo("FAILED");
        assertThat(failed.get("error").asString()).contains("did not accept the login");
        JsonNode health = source(sourceId).get("health");
        assertThat(health.get("consecutiveFailures").asInt()).isEqualTo(1);
        assertThat(health.get("lastError").asString()).contains("did not accept the login");
        assertThat(health.get("lastSuccessAt").isNull()).isFalse();
        assertThat(source(sourceId).get("checkpoint").get("exportId").asString()).isEqualTo("export-1");
        assertThat(count("course")).isEqualTo(1);

        server.authorize(CLIENT_KEY.getPublic());
        assertThat(sync(sourceId).get("status").asString()).isEqualTo("COMPLETED");
        assertThat(source(sourceId).get("health").get("consecutiveFailures").asInt()).isZero();
        assertThat(source(sourceId).get("health").get("lastError").isNull()).isTrue();
        assertThat(count("course")).isEqualTo(2);
    }

    @Test
    void aServerThatCannotBeReachedIsRetriedThenFailsOnceAndIsRecordedOnce() throws IOException {
        UUID sourceId = createSftpSource(server, server.fingerprint());
        export(sourceId).write();
        server.close();

        JsonNode failed = sync(sourceId);

        assertThat(failed.get("status").asString()).isEqualTo("FAILED");
        assertThat(count("academic_sync", "status = 'FAILED'")).isEqualTo(1);
        assertThat(inTenant(() -> jdbc.sql("SELECT attempts FROM job WHERE type = 'SYNC_ACADEMIC_SOURCE'").query(Integer.class).single())).isEqualTo(3);
        assertThat(source(sourceId).get("health").get("consecutiveFailures").asInt()).isEqualTo(1);
    }

    @Test
    void aLinkInTheExportIsNotFollowed() throws IOException {
        UUID sourceId = createSftpSource(server, server.fingerprint());
        Path outside = Files.createDirectory(sftpRoot.resolve("outside"));
        byte[] bytes = "Fictional. Prototype data. Behind a link.".getBytes(StandardCharsets.UTF_8);
        Files.write(outside.resolve("a.txt"), bytes);
        Files.createSymbolicLink(exportDirectory.resolve("linked"), outside);
        export(sourceId).clear().program("P1", "Fictional counseling program").course("C1", "P1", "COUN 600", "2026-27", "3", true)
                .listDocument(ExportFolder.entry("D1", 1, "linked/a.txt", "SYLLABUS", "course", "C1",
                        com.lexvay.document.DocumentService.sha256(bytes))).write();

        JsonNode failed = sync(sourceId);

        assertThat(failed.get("status").asString()).isEqualTo("FAILED");
        assertThat(failed.get("error").asString()).contains("symbolic link");
        assertThat(count("program")).isZero();
    }

    @Test
    void aKeyFileThatTheVariableDoesNotNameIsRefusedBeforeConnecting() {
        Map<String, Object> body = new HashMap<>(sftpSource(server, server.fingerprint()));
        body.put("privateKeyEnv", "LEXVAY_ACADEMIC_KEY_NOT_SET");
        UUID sourceId = UUID.fromString(read(post("/api/v1/academic-sources", body)).get("id").asString());
        export(sourceId).write();

        JsonNode failed = sync(sourceId);

        assertThat(failed.get("status").asString()).isEqualTo("FAILED");
        assertThat(failed.get("error").asString()).contains("LEXVAY_ACADEMIC_KEY_NOT_SET").contains("does not name a key file");
        assertThat(server.authenticationAttempts()).isZero();
    }
}
