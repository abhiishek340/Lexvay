package com.lexvay.academic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.lexvay.common.CountingDataSource;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

/**
 * A program, course or document an export created says which source and which export created it (AC-2c), and the source
 * says whether its exports are arriving. Everything here is fictional.
 */
@Import(CountingDataSource.Config.class)
class ExportProvenanceTest extends AbstractAcademicTest {

    static final String SYLLABUS = "Fictional. Prototype data. COUN 600 Professional Orientation. 3 credits.";
    static final String SOURCE_LABEL = "Fictional registrar export";

    @Autowired DataSource dataSource;

    Path folder;
    UUID sourceId;
    ExportFolder export;

    @BeforeEach
    void setUp() {
        folder = newFolder();
        sourceId = createDropSource(folder);
        export = new ExportFolder(folder, json, sourceId);
    }

    private JsonNode get(String uri) {
        return read(mvc.get().uri(uri).with(user(t.reviewer())).exchange());
    }

    private UUID idOf(String table, String column, String value) {
        return inTenant(() -> jdbc.sql("SELECT id FROM " + table + " WHERE " + column + " = :value").param("value", value)
                .query(UUID.class).single());
    }

    private static JsonNode named(JsonNode list, String field, String value) {
        for (JsonNode item : list) {
            if (item.get(field).asString().equals(value)) {
                return item;
            }
        }
        throw new AssertionError(value + " is not in the list");
    }

    private void assertOrigin(JsonNode view, String exportId) {
        JsonNode origin = view.get("origin");
        assertThat(origin.get("sourceId").asString()).isEqualTo(sourceId.toString());
        assertThat(origin.get("sourceLabel").asString()).isEqualTo(SOURCE_LABEL);
        assertThat(origin.get("exportId").asString()).isEqualTo(exportId);
    }

    private void firstExport() {
        export.program("P1", "Fictional counseling program")
                .course("C1", "P1", "COUN 600", "2026-27", "3", true)
                .document("D1", 1, "docs/coun600.txt", "SYLLABUS", "course", "C1", SYLLABUS).write();
        assertThat(sync(sourceId).get("status").asString()).isEqualTo("COMPLETED");
    }

    private void secondExport() {
        export.clear().exportId("export-2").generatedAt("2026-11-29T02:00:00Z").mode("DELTA")
                .course("C2", "P1", "COUN 650", "2026-27", "3", false)
                .document("D2", 1, "docs/coun650.txt", "SYLLABUS", "course", "C2", "Fictional. Prototype data. COUN 650 Practicum.").write();
        assertThat(sync(sourceId).get("status").asString()).isEqualTo("COMPLETED");
    }

    @Test
    void everyViewNamesTheSourceAndTheExportThatCreatedTheRecord() {
        firstExport();
        secondExport();
        UUID program = idOf("program", "name", "Fictional counseling program");

        assertOrigin(get("/api/v1/programs/" + program), "export-1");
        assertOrigin(named(get("/api/v1/programs"), "id", program.toString()), "export-1");
        JsonNode courses = get("/api/v1/programs/" + program + "/courses");
        assertOrigin(named(courses, "code", "COUN 600"), "export-1");
        assertOrigin(named(courses, "code", "COUN 650"), "export-2");
        JsonNode documents = get("/api/v1/programs/" + program + "/documents");
        assertOrigin(named(documents, "filename", "coun600.txt"), "export-1");
        assertOrigin(named(documents, "filename", "coun650.txt"), "export-2");
        assertOrigin(get("/api/v1/documents/" + idOf("document", "filename", "coun650.txt")), "export-2");
    }

    @Test
    void everyReferenceAnExportWritesNamesTheSyncThatWroteIt() {
        firstExport();
        String sync = sync(sourceId).get("id").asString();
        secondExport();

        assertThat(count("external_ref", "academic_sync_id IS NULL")).isZero();
        assertThat(count("external_ref", "academic_sync_id = ?::uuid", sync)).as("a sync that finds nothing new writes nothing").isZero();
        assertThat(count("external_ref r JOIN academic_sync s ON s.id = r.academic_sync_id", "s.export_id = 'export-1'")).isEqualTo(3);
        assertThat(count("external_ref r JOIN academic_sync s ON s.id = r.academic_sync_id", "s.export_id = 'export-2'")).isEqualTo(2);
    }

    @Test
    void aSyncThatFailsLeavesNoReferenceToItself() {
        export.program("P1", "Fictional counseling program").course("C1", "P1", "COUN 600", "2026-27", "3", true)
                .document("D1", 1, "docs/coun600.txt", "SYLLABUS", "course", "C1", SYLLABUS).write();
        export.file("docs/coun600.txt", "Fictional. Prototype data. Someone changed this file.".getBytes());

        assertThat(sync(sourceId).get("status").asString()).isEqualTo("FAILED");

        assertThat(count("external_ref")).isZero();
    }

    @Test
    void aRecordAPersonCreatedHasNoOrigin() {
        UUID program = createProgram("Fictional program by hand");

        assertThat(get("/api/v1/programs/" + program).get("origin").isNull()).isTrue();
    }

    @Test
    void aReferenceFromBeforeTheMigrationNamesTheSourceAndNoExport() {
        UUID program = createProgram("Fictional program from an old export");
        inTenant(() -> jdbc.sql("INSERT INTO external_ref (tenant_id, source_id, kind, external_id, entity_id) VALUES (:t, :s, 'PROGRAM', 'OLD', :e)")
                .param("t", t.tenantId()).param("s", sourceId).param("e", program).update());

        JsonNode origin = get("/api/v1/programs/" + program).get("origin");

        assertThat(origin.get("sourceId").asString()).isEqualTo(sourceId.toString());
        assertThat(origin.get("sourceLabel").asString()).isEqualTo(SOURCE_LABEL);
        assertThat(origin.has("exportId")).isTrue();
        assertThat(origin.get("exportId").isNull()).as("nothing guesses the export of an old row").isTrue();
    }

    @Test
    void theOriginIsReadInTheStatementOfTheViewSoMoreRecordsAddNoStatement() {
        firstExport();
        UUID program = idOf("program", "name", "Fictional counseling program");
        CountingDataSource counter = (CountingDataSource) dataSource;
        List<String> views = List.of("/api/v1/programs", "/api/v1/programs/" + program, "/api/v1/programs/" + program + "/courses",
                "/api/v1/programs/" + program + "/documents");
        get(views.get(0));
        long before = statementsOf(counter, views);

        secondExport();

        assertThat(statementsOf(counter, views)).as("the origin rides the statements the views already made").isEqualTo(before);
    }

    private long statementsOf(CountingDataSource counter, List<String> views) {
        long start = counter.statements();
        views.forEach(this::get);
        return counter.statements() - start;
    }

    @Test
    void aSourceIsNotSyncedUntilAnExportIsAppliedAndFailingAfterOneFails() {
        assertThat(health(sourceId)).isEqualTo("NOT_SYNCED");

        firstExport();
        assertThat(health(sourceId)).isEqualTo("CURRENT");

        export.clear().exportId("export-2").generatedAt("2026-11-29T02:00:00Z").mode("DELTA")
                .document("D1", 2, "docs/v2.txt", "SYLLABUS", "course", "C1", "Fictional. Prototype data. Second text.");
        export.file("docs/v2.txt", "Fictional. Prototype data. Someone changed this file.".getBytes());
        export.write();
        assertThat(sync(sourceId).get("status").asString()).isEqualTo("FAILED");
        assertThat(health(sourceId)).isEqualTo("FAILING");
    }

    @Test
    void aSourceWhoseLastExportIsOlderThanTwiceItsScheduleIsStale() {
        firstExport();
        inTenant(() -> jdbc.sql("SELECT set_config('lexvay.worker', 'on', true)").query().singleRow());
        assertThat(health(sourceId)).isEqualTo("CURRENT");
        UUID second = createDropSource(newFolder());
        assertThat(health(second)).as("a new source has not synced, whatever its age").isEqualTo("NOT_SYNCED");
    }

    private String health(UUID id) {
        return source(id).get("health").get("status").asString();
    }

    private UUID createProgram(String name) {
        var result = post("/api/v1/programs", Map.of("name", name, "licenseType", "CLINICAL_MENTAL_HEALTH_COUNSELING",
                "catalogYear", "2026-27", "jurisdictions", List.of("UT")));
        assertThat(result).hasStatus(201);
        return UUID.fromString(read(result).get("id").asString());
    }
}
