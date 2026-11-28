package com.lexvay.academic;

import static com.lexvay.common.TestCsrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.lexvay.auth.LexvayUser;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/** The academic source endpoints: who may change what, what is refused at registration, and the audit row of each write. */
class AcademicSourceApiTest extends AbstractAcademicTest {

    private static final String FINGERPRINT = "SHA256:NJQCSRhTKPjKLMnK0YsP82gv6H8fp2CmWi+laCpaZOs";

    private MvcTestResult as(LexvayUser actor, String method, String uri, Object body) {
        var request = switch (method) {
            case "POST" -> mvc.post();
            case "PUT" -> mvc.put();
            default -> throw new IllegalArgumentException(method);
        };
        var builder = request.uri(uri).with(user(actor)).with(csrf());
        return body == null ? builder.exchange() : builder.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)).exchange();
    }

    private Map<String, Object> sftp() {
        return new HashMap<>(Map.of("label", "Fictional SFTP export", "kind", "SFTP", "scheduleMinutes", 120, "host", "files.example.test",
                "user", "lexvay-export", "remoteDirectory", "/exports/lexvay", "hostKeyFingerprint", FINGERPRINT,
                "privateKeyEnv", "LEXVAY_ACADEMIC_KEY_FICTIONAL"));
    }

    private Map<String, Object> folder() {
        return new HashMap<>(dropSource("northfield", 60));
    }

    private Map<String, Object> with(Map<String, Object> body, String key, Object value) {
        body.put(key, value);
        return body;
    }

    private Map<String, Object> without(Map<String, Object> body, String key) {
        body.remove(key);
        return body;
    }

    @Test
    void aDropFolderIsAddedByAnAdministratorAndAudited() {
        var result = post("/api/v1/academic-sources", with(folder(), "programScope", List.of("P1", "P2")));

        assertThat(result).hasStatus(201);
        JsonNode source = read(result);
        UUID id = UUID.fromString(source.get("id").asString());
        assertThat(source.get("kind").asString()).isEqualTo("DROP_FOLDER");
        assertThat(source.get("connection").get("dropPath").asString()).isEqualTo("northfield");
        assertThat(source.get("programScope")).extracting(JsonNode::asString).containsExactly("P1", "P2");
        assertThat(source.get("active").asBoolean()).isTrue();
        assertThat(source.get("checkpoint").isNull()).isTrue();
        assertThat(source.get("health").get("consecutiveFailures").asInt()).isZero();
        assertThat(source.get("health").get("lastAttemptAt").isNull()).isTrue();

        var entry = inTenant(() -> audit.forEntity(id)).get(0);
        assertThat(entry.action()).isEqualTo("ACADEMIC_SOURCE_CREATED");
        assertThat(entry.userId()).isEqualTo(t.admin().id());
        assertThat(entry.detail()).containsEntry("dropPath", "northfield").containsEntry("kind", "DROP_FOLDER");
    }

    @Test
    void anSftpSourceNamesItsHostKeyAndWhereTheKeyIsAndNeverHoldsTheKey() {
        var result = post("/api/v1/academic-sources", sftp());

        assertThat(result).hasStatus(201);
        JsonNode connection = read(result).get("connection");
        assertThat(connection.get("host").asString()).isEqualTo("files.example.test");
        assertThat(connection.get("port").asInt()).as("the default SFTP port").isEqualTo(22);
        assertThat(connection.get("hostKeyFingerprint").asString()).isEqualTo(FINGERPRINT);
        assertThat(connection.get("privateKeyEnv").asString()).isEqualTo("LEXVAY_ACADEMIC_KEY_FICTIONAL");
        UUID id = UUID.fromString(read(result).get("id").asString());
        var entry = inTenant(() -> audit.forEntity(id)).get(0);
        assertThat(entry.detail()).containsEntry("hostKeyFingerprint", FINGERPRINT).containsEntry("privateKeyEnv", "LEXVAY_ACADEMIC_KEY_FICTIONAL");
    }

    @Test
    void onlyAnAdministratorChangesAnything() {
        UUID id = createDropSource(newFolder());
        for (LexvayUser other : List.of(t.contributor(), t.reviewer(), t.signer())) {
            assertThat(as(other, "POST", "/api/v1/academic-sources", folder())).hasStatus(403);
            assertThat(as(other, "PUT", "/api/v1/academic-sources/" + id, Map.of("active", false, "scheduleMinutes", 60))).hasStatus(403);
            assertThat(as(other, "POST", "/api/v1/academic-sources/" + id + "/sync", null)).hasStatus(403);
            assertThat(mvc.get().uri("/api/v1/academic-sources").with(user(other)).exchange()).hasStatus(200);
            assertThat(mvc.get().uri("/api/v1/academic-sources/" + id + "/syncs").with(user(other)).exchange()).hasStatus(200);
        }
        assertThat(source(id).get("active").asBoolean()).isTrue();
        assertThat(count("job", "type = 'SYNC_ACADEMIC_SOURCE'")).isZero();
    }

    static List<Object[]> refusedSources() {
        return List.of(
                new Object[] {"a drop folder without a path", "folder", "dropPath", null},
                new Object[] {"a drop folder that climbs out of the root", "folder", "dropPath", "../outside"},
                new Object[] {"a drop folder with an absolute path", "folder", "dropPath", "/etc"},
                new Object[] {"a drop folder with SFTP settings", "folder", "host", "files.example.test"},
                new Object[] {"an SFTP source with a drop path", "sftp", "dropPath", "northfield"},
                new Object[] {"an SFTP source without a host", "sftp", "host", null},
                new Object[] {"an SFTP source without a host key", "sftp", "hostKeyFingerprint", null},
                new Object[] {"an SFTP source without a key variable", "sftp", "privateKeyEnv", null},
                new Object[] {"an SFTP source with a fingerprint that is not SHA-256", "sftp", "hostKeyFingerprint", "MD5:aa:bb"},
                new Object[] {"an SFTP source with a key variable of another name", "sftp", "privateKeyEnv", "LEXVAY_DB_APP_PASSWORD"},
                new Object[] {"an SFTP source with a relative directory", "sftp", "remoteDirectory", "exports"},
                new Object[] {"an SFTP source with a directory that climbs", "sftp", "remoteDirectory", "/exports/../etc"},
                new Object[] {"an SFTP source with a port of zero", "sftp", "port", 0},
                new Object[] {"a schedule under fifteen minutes", "folder", "scheduleMinutes", 14},
                new Object[] {"a schedule over a week", "folder", "scheduleMinutes", 10081},
                new Object[] {"a blank label", "folder", "label", "  "},
                new Object[] {"an unknown kind", "folder", "kind", "FTP"},
                new Object[] {"a scope with a blank id", "folder", "programScope", List.of("P1", " ")});
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("refusedSources")
    void whatCannotBeRunIsRefusedAtRegistration(String name, String base, String key, Object value) {
        Map<String, Object> body = base.equals("folder") ? folder() : sftp();
        if (value == null) {
            without(body, key);
        } else {
            with(body, key, value);
        }

        var result = post("/api/v1/academic-sources", body);

        assertThat(result).hasStatus(400);
        assertThat(count("academic_source")).isZero();
    }

    @Test
    void anAdministratorPausesASourceAndSetsItsScheduleAndNothingElseChanges() {
        UUID id = createDropSource(newFolder());
        JsonNode before = source(id);

        var result = as(t.admin(), "PUT", "/api/v1/academic-sources/" + id, Map.of("active", false, "scheduleMinutes", 240));

        assertThat(result).hasStatus(200);
        JsonNode after = read(result);
        assertThat(after.get("active").asBoolean()).isFalse();
        assertThat(after.get("scheduleMinutes").asInt()).isEqualTo(240);
        assertThat(after.get("connection")).isEqualTo(before.get("connection"));
        assertThat(after.get("label")).isEqualTo(before.get("label"));
        var entry = inTenant(() -> audit.forEntity(id)).stream().filter(e -> e.action().equals("ACADEMIC_SOURCE_CHANGED")).findFirst().orElseThrow();
        assertThat(entry.userId()).isEqualTo(t.admin().id());
        assertThat(entry.detail()).containsEntry("active", false).containsEntry("previousActive", true)
                .containsEntry("scheduleMinutes", 240).containsEntry("previousScheduleMinutes", 60);
    }

    @Test
    void aSyncRequestIsAuditedWithItsJob() {
        UUID id = createDropSource(newFolder());

        var result = post("/api/v1/academic-sources/" + id + "/sync", null);

        assertThat(result).hasStatus(202);
        String jobId = read(result).get("jobId").asString();
        var entry = inTenant(() -> audit.forEntity(id)).stream().filter(e -> e.action().equals("ACADEMIC_SYNC_REQUESTED")).findFirst().orElseThrow();
        assertThat(entry.userId()).isEqualTo(t.admin().id());
        assertThat(entry.detail()).containsEntry("jobId", jobId);
        assertThat(count("job", "id = ?::uuid AND entity_id = ? AND type = 'SYNC_ACADEMIC_SOURCE'", jobId, id)).isEqualTo(1);
    }

    @Test
    void anUnknownSourceIsNotFound() {
        String unknown = "/api/v1/academic-sources/" + UUID.randomUUID();

        assertThat(as(t.admin(), "PUT", unknown, Map.of("active", true, "scheduleMinutes", 60))).hasStatus(404);
        assertThat(as(t.admin(), "POST", unknown + "/sync", null)).hasStatus(404);
        assertThat(mvc.get().uri(unknown + "/syncs").with(user(t.admin())).exchange()).hasStatus(404);
    }

    @Test
    void theSyncListIsNewestFirstAndLimited() {
        UUID id = createDropSource(newFolder());
        sync(id);
        sync(id);
        sync(id);

        JsonNode all = read(mvc.get().uri("/api/v1/academic-sources/" + id + "/syncs").with(user(t.admin())).exchange());
        JsonNode one = read(mvc.get().uri("/api/v1/academic-sources/" + id + "/syncs?limit=1").with(user(t.admin())).exchange());

        assertThat(all).hasSize(3);
        assertThat(one).hasSize(1);
        assertThat(one.get(0).get("id")).isEqualTo(all.get(0).get("id"));
        assertThat(all.get(0).get("finishedAt").asString()).isGreaterThanOrEqualTo(all.get(2).get("finishedAt").asString());
    }
}
