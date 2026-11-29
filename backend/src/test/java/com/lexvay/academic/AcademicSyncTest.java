package com.lexvay.academic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * A drop folder, end to end: the manifest is read, verified and applied through the services of the product, and the
 * report, the health and the audit trail say what happened. Everything here is fictional.
 */
class AcademicSyncTest extends AbstractAcademicTest {

    static final String SYLLABUS = "Fictional. Prototype data. COUN 600 Professional Orientation. 3 credits. The course covers professional ethics.";

    Path folder;
    UUID sourceId;
    ExportFolder export;

    @BeforeEach
    void setUp() {
        folder = newFolder();
        sourceId = createDropSource(folder);
        export = new ExportFolder(folder, json, sourceId);
    }

    /** The first curriculum of most tests: one program, a required and an elective course, one syllabus. */
    private ExportFolder curriculum() {
        return export.program("P1", "Fictional counseling program")
                .course("C1", "P1", "COUN 600", "2026-27", "3", true)
                .course("C2", "P1", "COUN 650", "2026-27", "3", false)
                .document("D1", 1, "docs/coun600.txt", "SYLLABUS", "course", "C1", SYLLABUS);
    }

    private static JsonNode counts(JsonNode sync) {
        return sync.get("report").get("counts");
    }

    private static void assertFailed(JsonNode sync, String reason) {
        assertThat(sync.get("status").asString()).isEqualTo("FAILED");
        assertThat(sync.get("error").asString()).contains(reason);
    }

    private UUID idOf(String table, String column, String value) {
        return inTenant(() -> jdbc.sql("SELECT id FROM " + table + " WHERE " + column + " = :value").param("value", value)
                .query(UUID.class).single());
    }

    private void assertNothingWasApplied() {
        assertThat(count("program")).isZero();
        assertThat(count("course")).isZero();
        assertThat(count("document")).isZero();
        assertThat(count("external_ref")).isZero();
    }

    @Test
    void aFullExportBuildsTheCurriculumThroughTheServices() {
        curriculum().write();

        JsonNode sync = sync(sourceId);

        assertThat(sync.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(sync.get("exportId").asString()).isEqualTo("export-1");
        assertThat(sync.get("mode").asString()).isEqualTo("FULL");
        assertThat(counts(sync).get("programsCreated").asInt()).isEqualTo(1);
        assertThat(counts(sync).get("coursesCreated").asInt()).isEqualTo(2);
        assertThat(counts(sync).get("documentsStored").asInt()).isEqualTo(1);
        assertThat(count("program")).isEqualTo(1);
        assertThat(count("course")).isEqualTo(2);
        assertThat(count("course_version")).isEqualTo(2);
        assertThat(count("external_ref")).isEqualTo(4);
        assertThat(source(sourceId).get("checkpoint").get("exportId").asString()).isEqualTo("export-1");
        assertThat(source(sourceId).get("health").get("consecutiveFailures").asInt()).isZero();
        assertThat(source(sourceId).get("health").get("lastError").isNull()).isTrue();

        // The document went through the ingest pipeline, and the course went through the pathway placement of AC-1.
        UUID document = idOf("document", "filename", "coun600.txt");
        assertThat(count("document_page", "document_id = ?", document)).isEqualTo(1);
        assertThat(count("pathway_group", "label IN ('Required courses', 'Electives')")).isEqualTo(2);
        UUID program = idOf("program", "name", "Fictional counseling program");
        var pathway = read(mvc.get().uri("/api/v1/programs/" + program + "/pathway").with(user(t.admin())).exchange());
        assertThat(pathway.get("groups").get(0).get("label").asString()).isEqualTo("Required courses");
        assertThat(pathway.get("groups").get(0).get("members").get(0).get("credits").decimalValue()).isEqualByComparingTo("3");

        // Every step is audited as the system, and the sync names its counts.
        UUID course = idOf("course", "code", "COUN 600");
        var entry = inTenant(() -> audit.forEntity(course)).get(0);
        assertThat(entry.action()).isEqualTo("COURSE_CREATED");
        assertThat(entry.userId()).isNull();
        assertThat(actions(sourceId)).contains("ACADEMIC_SOURCE_CREATED", "ACADEMIC_SYNC_REQUESTED", "ACADEMIC_SYNC_COMPLETED");
        var completed = inTenant(() -> audit.forEntity(sourceId)).stream().filter(e -> e.action().equals("ACADEMIC_SYNC_COMPLETED")).findFirst().orElseThrow();
        assertThat(completed.userId()).isNull();
        assertThat(completed.detail()).containsEntry("exportId", "export-1");
        assertThat(actions(idOf("document", "filename", "coun600.txt"))).contains("DOCUMENT_UPLOADED", "DOCUMENT_INGESTED");
    }

    @Test
    void aDeltaChangesWhatItListsAndNothingElse() {
        curriculum().write();
        sync(sourceId);

        export.clear().exportId("export-2").generatedAt("2026-11-29T02:00:00Z").mode("DELTA")
                .course("C1", "P1", "COUN 600", "2026-27", "4", true)
                .course("C3", "P1", "COUN 660", "2026-27", "6", false).write();
        JsonNode sync = sync(sourceId);

        assertThat(sync.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(sync.get("mode").asString()).isEqualTo("DELTA");
        assertThat(counts(sync).get("courseVersionsAdded").asInt()).isEqualTo(1);
        assertThat(counts(sync).get("coursesCreated").asInt()).isEqualTo(1);
        assertThat(counts(sync).get("notInLastFull").asInt()).as("a delta lists only what changed").isZero();
        assertThat(count("course")).isEqualTo(3);
        assertThat(count("course_version")).isEqualTo(4);
        UUID course = idOf("course", "code", "COUN 600");
        assertThat(count("course_version", "course_id = ? AND credits = 3 AND supersedes_id IS NULL", course)).as("the old version stays").isEqualTo(1);
        assertThat(count("course_version", "course_id = ? AND credits = 4 AND supersedes_id IS NOT NULL", course)).isEqualTo(1);
        assertThat(count("change_event", "kind = 'COURSE_VERSION'")).isEqualTo(1);
        assertThat(count("document")).isEqualTo(1);
        assertThat(source(sourceId).get("checkpoint").get("exportId").asString()).isEqualTo("export-2");
        assertThat(count("academic_sync")).isEqualTo(2);
    }

    @Test
    void theSameExportAgainIsANoOp() {
        curriculum().write();
        sync(sourceId);
        long audits = count("audit_log");
        JsonNode lastSuccess = source(sourceId).get("health").get("lastSuccessAt");

        JsonNode second = sync(sourceId);

        assertThat(second.get("exportId").asString()).isEqualTo("export-1");
        assertThat(count("academic_sync")).as("nothing new is recorded").isEqualTo(1);
        assertThat(count("program")).isEqualTo(1);
        assertThat(count("course_version")).isEqualTo(2);
        assertThat(count("document")).isEqualTo(1);
        assertThat(count("audit_log")).as("only the request of the sync is audited").isEqualTo(audits + 1);
        assertThat(source(sourceId).get("health").get("lastSuccessAt").asString()).isNotEqualTo(lastSuccess.asString());
        assertThat(inTenant(() -> jdbc.sql("SELECT status FROM job WHERE type = 'SYNC_ACADEMIC_SOURCE' ORDER BY created_at DESC LIMIT 1")
                .query(String.class).single())).isEqualTo("DONE");
    }

    @Test
    void aChangedDocumentIsANewVersionBesideTheOldOne() {
        curriculum().write();
        sync(sourceId);

        export.clear().exportId("export-2").generatedAt("2026-11-29T02:00:00Z").mode("DELTA")
                .document("D1", 2, "docs/coun600-v2.txt", "SYLLABUS", "course", "C1", SYLLABUS + " Week 4: confidentiality.").write();
        JsonNode sync = sync(sourceId);

        assertThat(counts(sync).get("documentsStored").asInt()).isEqualTo(1);
        assertThat(count("document")).as("the first version is kept").isEqualTo(2);
        assertThat(count("external_ref", "kind = 'DOCUMENT' AND external_id = 'D1'")).isEqualTo(2);
        assertThat(count("document", "course_version_id IS NOT NULL")).isEqualTo(2);
    }

    @Test
    void aVersionBroughtInOnceIsNotReadAgainAndNeverChanged() throws IOException {
        curriculum().write();
        sync(sourceId);

        export.clear().exportId("export-2").generatedAt("2026-11-29T02:00:00Z")
                .document("D1", 1, "docs/coun600.txt", "SYLLABUS", "course", "C1", SYLLABUS).write();
        Files.delete(folder.resolve("docs/coun600.txt"));
        JsonNode same = sync(sourceId);
        assertThat(same.get("status").asString()).as("the file of a known version is not read").isEqualTo("COMPLETED");
        assertThat(counts(same).get("documentsUnchanged").asInt()).isEqualTo(1);

        export.clear().exportId("export-3").generatedAt("2026-11-30T02:00:00Z")
                .document("D1", 1, "docs/other.txt", "SYLLABUS", "course", "C1", "Fictional. Prototype data. A different text.").write();
        assertFailed(sync(sourceId), "needs a new version number");

        export.clear().exportId("export-4").generatedAt("2026-12-01T02:00:00Z")
                .document("D1", 3, "docs/v3.txt", "SYLLABUS", "course", "C1", "Fictional. Prototype data. Third text.").write();
        assertThat(sync(sourceId).get("status").asString()).isEqualTo("COMPLETED");

        export.clear().exportId("export-5").generatedAt("2026-12-02T02:00:00Z")
                .document("D1", 2, "docs/v2.txt", "SYLLABUS", "course", "C1", "Fictional. Prototype data. Second text.").write();
        assertFailed(sync(sourceId), "is older than a version already brought in");
        assertThat(count("document")).isEqualTo(2);
    }

    @Test
    void aFileThatIsNotWhatTheManifestSaysIsRefusedAndNothingIsApplied() throws IOException {
        curriculum().write();
        Files.writeString(folder.resolve("docs/coun600.txt"), "Fictional. Prototype data. Someone changed this file.");

        JsonNode sync = sync(sourceId);

        assertFailed(sync, "does not match the SHA-256 in the manifest");
        assertThat(sync.get("exportId").isNull()).isTrue();
        assertNothingWasApplied();
        assertThat(source(sourceId).get("checkpoint").isNull()).isTrue();
        assertThat(source(sourceId).get("health").get("consecutiveFailures").asInt()).isEqualTo(1);
        assertThat(source(sourceId).get("health").get("lastError").asString()).contains("SHA-256");
        assertThat(actions(sourceId)).contains("ACADEMIC_SYNC_FAILED");
        var failed = inTenant(() -> audit.forEntity(sourceId)).stream().filter(e -> e.action().equals("ACADEMIC_SYNC_FAILED")).findFirst().orElseThrow();
        assertThat(failed.detail().get("reason").toString()).doesNotContain("Someone changed");
    }

    @Test
    void aPathThatLeavesTheExportIsRefusedEvenWhenTheHashIsRight() throws IOException {
        byte[] secret = "Fictional. Prototype data. A file next to the export, not in it.".getBytes(StandardCharsets.UTF_8);
        Files.write(folder.resolveSibling(folder.getFileName() + "-next-to.txt"), secret);
        export.program("P1", "Fictional counseling program").course("C1", "P1", "COUN 600", "2026-27", "3", true)
                .listDocument(ExportFolder.entry("D1", 1, "../" + folder.getFileName() + "-next-to.txt", "SYLLABUS", "course", "C1",
                        com.lexvay.document.DocumentService.sha256(secret)))
                .write();

        assertFailed(sync(sourceId), "leaves the export");
        assertNothingWasApplied();
    }

    @Test
    void aSymbolicLinkInTheExportIsNotFollowed() throws IOException {
        Path outside = Files.createDirectory(folder.resolveSibling(folder.getFileName() + "-outside"));
        byte[] bytes = "Fictional. Prototype data. A file behind a link.".getBytes(StandardCharsets.UTF_8);
        Files.write(outside.resolve("a.txt"), bytes);
        Files.createSymbolicLink(folder.resolve("linked"), outside);
        export.program("P1", "Fictional counseling program").course("C1", "P1", "COUN 600", "2026-27", "3", true)
                .listDocument(ExportFolder.entry("D1", 1, "linked/a.txt", "SYLLABUS", "course", "C1",
                        com.lexvay.document.DocumentService.sha256(bytes)))
                .write();

        assertFailed(sync(sourceId), "symbolic link");
        assertNothingWasApplied();
    }

    /** SEC-4: each file is bounded and the manifest lists at most 20 000 of them, so the sum of an export is bounded as well (the tests run with 1 MB). */
    @Test
    void anExportWhoseDocumentsAreLargerTogetherThanTheLimitIsRefusedAndNothingIsApplied() {
        String first = "Fictional. Prototype data. " + "a".repeat(600_000);
        String second = "Fictional. Prototype data. " + "b".repeat(600_000);
        export.program("P1", "Fictional counseling program").course("C1", "P1", "COUN 600", "2026-27", "3", true)
                .document("D1", 1, "docs/one.txt", "SYLLABUS", "course", "C1", first)
                .document("D2", 1, "docs/two.txt", "SYLLABUS", "course", "C1", second).write();

        JsonNode sync = sync(sourceId);

        assertFailed(sync, "larger than 1048576 bytes together");
        assertFailed(sync, "\"D2\"");
        assertNothingWasApplied();
    }

    @Test
    void anExportWhoseDocumentsFitTheLimitTogetherIsApplied() {
        String first = "Fictional. Prototype data. " + "a".repeat(400_000);
        String second = "Fictional. Prototype data. " + "b".repeat(400_000);
        export.program("P1", "Fictional counseling program").course("C1", "P1", "COUN 600", "2026-27", "3", true)
                .document("D1", 1, "docs/one.txt", "SYLLABUS", "course", "C1", first)
                .document("D2", 1, "docs/two.txt", "SYLLABUS", "course", "C1", second).write();

        assertThat(sync(sourceId).get("status").asString()).isEqualTo("COMPLETED");
        assertThat(count("document")).isEqualTo(2);
    }

    @Test
    void aHardLinkInTheExportIsNotReadEvenWhenTheHashIsRight() throws IOException {
        Path outside = Files.createDirectory(folder.resolveSibling(folder.getFileName() + "-outside"));
        byte[] bytes = "Fictional. Prototype data. A file with a second name.".getBytes(StandardCharsets.UTF_8);
        Files.write(outside.resolve("a.txt"), bytes);
        Files.createDirectories(folder.resolve("docs"));
        Files.createLink(folder.resolve("docs/a.txt"), outside.resolve("a.txt"));
        export.program("P1", "Fictional counseling program").course("C1", "P1", "COUN 600", "2026-27", "3", true)
                .listDocument(ExportFolder.entry("D1", 1, "docs/a.txt", "SYLLABUS", "course", "C1",
                        com.lexvay.document.DocumentService.sha256(bytes)))
                .write();

        assertFailed(sync(sourceId), "hard link");
        assertNothingWasApplied();
    }

    @Test
    void aKeyThatSuggestsStudentDataRefusesTheWholeExport() {
        curriculum().set("studentCount", 12).write();

        JsonNode sync = sync(sourceId);

        assertFailed(sync, "data about students");
        assertNothingWasApplied();
        assertThat(sync.get("error").asString()).doesNotContain("12");
    }

    @Test
    void aFieldTheSchemaDoesNotKnowRefusesTheExport() {
        curriculum().set("campus", "north").write();

        assertFailed(sync(sourceId), "does not follow schema 1");
        assertNothingWasApplied();
    }

    @Test
    void aMissingManifestIsAFailureTheHealthShows() {
        JsonNode sync = sync(sourceId);

        assertFailed(sync, "manifest.json");
        assertThat(source(sourceId).get("health").get("consecutiveFailures").asInt()).isEqualTo(1);
        sync(sourceId);
        assertThat(source(sourceId).get("health").get("consecutiveFailures").asInt()).isEqualTo(2);
    }

    @Test
    void aFailureMidwayKeepsTheCheckpointAndTheRetryCompletes() throws IOException {
        curriculum().write();
        sync(sourceId);

        export.clear().exportId("export-2").generatedAt("2026-11-29T02:00:00Z").mode("DELTA")
                .course("C3", "P1", "COUN 660", "2026-27", "6", false)
                .listDocument(ExportFolder.entry("D2", 1, "docs/late.txt", "SYLLABUS", "course", "C3",
                        com.lexvay.document.DocumentService.sha256("Fictional. Prototype data. COUN 660.".getBytes(StandardCharsets.UTF_8))))
                .write();
        JsonNode failed = sync(sourceId);

        assertFailed(failed, "does not exist");
        assertThat(source(sourceId).get("checkpoint").get("exportId").asString()).isEqualTo("export-1");
        assertThat(count("course")).as("the course made before the failure is not kept").isEqualTo(2);
        assertThat(count("external_ref", "external_id = 'C3'")).isZero();

        Files.writeString(folder.resolve("docs/late.txt"), "Fictional. Prototype data. COUN 660.");
        JsonNode retried = sync(sourceId);

        assertThat(retried.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(source(sourceId).get("checkpoint").get("exportId").asString()).isEqualTo("export-2");
        assertThat(source(sourceId).get("health").get("consecutiveFailures").asInt()).isZero();
        assertThat(count("course")).isEqualTo(3);
        assertThat(count("document")).isEqualTo(2);
    }

    @Test
    void anExportForAnotherSourceIsRefused() {
        curriculum().set("sourceId", UUID.randomUUID().toString()).write();

        assertFailed(sync(sourceId), "is for the source");
        assertNothingWasApplied();
    }

    @Test
    void anOlderExportDoesNotUndoANewerOne() {
        curriculum().generatedAt("2026-11-29T02:00:00Z").write();
        sync(sourceId);

        export.clear().exportId("export-0").generatedAt("2026-11-01T02:00:00Z").program("P1", "Fictional counseling program").write();

        assertFailed(sync(sourceId), "was generated before the last export applied");
        assertThat(source(sourceId).get("checkpoint").get("exportId").asString()).isEqualTo("export-1");
    }

    @Test
    void onlyDeletedIdsWithdrawAndNothingIsRemoved() {
        curriculum().write();
        sync(sourceId);

        export.clear().exportId("export-2").generatedAt("2026-11-29T02:00:00Z").mode("DELTA").deleted("C2").deleted("D1").deleted("unknown-id").write();
        JsonNode sync = sync(sourceId);

        assertThat(counts(sync).get("withdrawn").asInt()).isEqualTo(2);
        assertThat(sync.get("report").get("withdrawn")).extracting(item -> item.get("id").asString()).containsExactlyInAnyOrder("C2", "D1");
        assertThat(sync.get("report").get("warnings").get(0).asString()).contains("unknown-id");
        assertThat(count("academic_tombstone")).isEqualTo(2);
        assertThat(count("academic_tombstone", "kind = 'COURSE' AND external_id = 'C2' AND export_id = 'export-2'")).isEqualTo(1);
        assertThat(count("course")).as("a withdrawal deletes nothing").isEqualTo(2);
        assertThat(count("document")).isEqualTo(1);

        export.exportId("export-3").generatedAt("2026-11-30T02:00:00Z").write();
        assertThat(counts(sync(sourceId)).get("withdrawn").asInt()).as("withdrawn once").isZero();
        assertThat(count("academic_tombstone")).isEqualTo(2);
    }

    @Test
    void anIdThatWasWithdrawnCannotBeListedAgain() {
        curriculum().write();
        sync(sourceId);
        export.clear().exportId("export-2").generatedAt("2026-11-29T02:00:00Z").mode("DELTA").deleted("C2").write();
        sync(sourceId);

        export.clear().exportId("export-3").generatedAt("2026-11-30T02:00:00Z").mode("DELTA")
                .course("C2", "P1", "COUN 650", "2026-27", "3", false).write();

        assertFailed(sync(sourceId), "was withdrawn by an earlier export");
    }

    @Test
    void whatAFullExportNoLongerListsIsReportedAndNotDeleted() {
        curriculum().write();
        sync(sourceId);

        export.clear().exportId("export-2").generatedAt("2026-11-29T02:00:00Z").program("P1", "Fictional counseling program")
                .course("C1", "P1", "COUN 600", "2026-27", "3", true).write();
        JsonNode sync = sync(sourceId);

        assertThat(sync.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(counts(sync).get("notInLastFull").asInt()).isEqualTo(2);
        assertThat(sync.get("report").get("notInLastFull")).extracting(item -> item.get("id").asString() + ":" + item.get("state").asString())
                .containsExactlyInAnyOrder("C2:NOT_IN_LAST_FULL", "D1:NOT_IN_LAST_FULL");
        assertThat(count("course")).isEqualTo(2);
        assertThat(count("document")).isEqualTo(1);
        assertThat(count("academic_tombstone")).isZero();
    }

    @Test
    void aSourceWithAScopeBringsInOnlyThoseProgramsAndCountsTheRest() {
        var scoped = post("/api/v1/academic-sources", Map.of("label", "Fictional scoped export", "kind", "DROP_FOLDER", "scheduleMinutes", 60,
                "dropPath", folder.getFileName().toString(), "programScope", List.of("P1", "P1")));
        UUID scopedId = UUID.fromString(read(scoped).get("id").asString());
        assertThat(read(scoped).get("programScope")).hasSize(1);
        new ExportFolder(folder, json, scopedId).program("P1", "Fictional counseling program").program("P2", "Fictional other program")
                .course("C1", "P1", "COUN 600", "2026-27", "3", true).course("C9", "P2", "ART 100", "2026-27", "3", true)
                .document("D1", 1, "docs/a.txt", "SYLLABUS", "course", "C1", SYLLABUS)
                .document("D9", 1, "docs/b.txt", "SYLLABUS", "course", "C9", "Fictional. Prototype data. ART 100.")
                .document("D8", 1, "docs/c.txt", "HANDBOOK", "program", "P2", "Fictional. Prototype data. A handbook of P2.").write();

        JsonNode sync = sync(scopedId);

        assertThat(sync.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(counts(sync).get("programsCreated").asInt()).isEqualTo(1);
        assertThat(counts(sync).get("outOfScope").asInt()).isEqualTo(4);
        assertThat(count("program")).isEqualTo(1);
        assertThat(count("course")).isEqualTo(1);
        assertThat(count("document")).isEqualTo(1);
    }

    @Test
    void aCourseCodeThatIsTakenIsRefused() {
        curriculum().write();
        sync(sourceId);

        export.clear().exportId("export-2").generatedAt("2026-11-29T02:00:00Z").mode("DELTA")
                .course("C9", "P1", "COUN 600", "2026-27", "3", true).write();

        assertFailed(sync(sourceId), "already exists in the program");
    }

    @Test
    void anItemThatRefersToWhatThisSourceNeverBroughtInIsRefused() {
        export.course("C1", "P1", "COUN 600", "2026-27", "3", true).write();

        assertFailed(sync(sourceId), "refers to the program \"P1\", which this source has not brought in");
    }

    @Test
    void anIdCannotChangeWhatItStandsFor() {
        curriculum().write();
        sync(sourceId);

        export.clear().exportId("export-2").generatedAt("2026-11-29T02:00:00Z").mode("DELTA").program("C1", "Fictional program").write();

        assertFailed(sync(sourceId), "already stands for a course");
    }

    @Test
    void aFileOfAnotherTypeOrNoContentCannotBeBroughtIn() throws IOException {
        curriculum().write();
        byte[] program = new byte[] {'M', 'Z', 0, 1, 2};
        export.file("docs/tool.exe", program);
        export.listDocument(ExportFolder.entry("D2", 1, "docs/tool.exe", "SYLLABUS", "course", "C1", com.lexvay.document.DocumentService.sha256(program))).write();

        assertFailed(sync(sourceId), "Unsupported file type");
        assertNothingWasApplied();
    }

    @Test
    void anHtmlFileAndAProgramDocumentAreBroughtIn() {
        export.program("P1", "Fictional counseling program")
                .document("H1", 1, "handbook.html", "HANDBOOK", "program", "P1",
                        "<!doctype html><html><body><p>Fictional. Prototype data. Handbook text.</p></body></html>").write();

        JsonNode sync = sync(sourceId);

        assertThat(sync.get("status").asString()).isEqualTo("COMPLETED");
        UUID document = idOf("document", "filename", "handbook.html");
        assertThat(count("document", "id = ? AND kind = 'HANDBOOK' AND course_version_id IS NULL AND program_id IS NOT NULL", document)).isEqualTo(1);
        assertThat(count("document_page", "document_id = ?", document)).isEqualTo(1);
    }

    @Test
    void contentTheProgramAlreadyHoldsIsNotStoredTwice() {
        curriculum().document("D2", 1, "docs/copy.txt", "SYLLABUS", "course", "C1", SYLLABUS).write();

        JsonNode sync = sync(sourceId);

        assertThat(counts(sync).get("documentsStored").asInt()).isEqualTo(1);
        assertThat(counts(sync).get("documentsAlreadyHeld").asInt()).isEqualTo(1);
        assertThat(count("document")).isEqualTo(1);
        assertThat(count("external_ref", "kind = 'DOCUMENT'")).isEqualTo(2);
    }

    @Test
    void groupsTheExportStatesReplaceThePlacementOfItsCourses() {
        export.program("P1", "Fictional counseling program")
                .course("C1", "P1", "COUN 600", "2026-27", "3", true)
                .course("C2", "P1", "COUN 650", "2026-27", "3", false)
                .course("C3", "P1", "COUN 660", "2026-27", "3", false)
                .group("G1", "P1", "2026-27", "Core", "ALL_OF", null, "C1")
                .group("G2", "P1", "2026-27", "Electives: choose 1", "CHOOSE_COUNT", 1, "C2", "C3").write();

        JsonNode sync = sync(sourceId);

        assertThat(counts(sync).get("groupsCreated").asInt()).isEqualTo(2);
        UUID program = idOf("program", "name", "Fictional counseling program");
        var pathway = read(mvc.get().uri("/api/v1/programs/" + program + "/pathway").with(user(t.admin())).exchange());
        assertThat(pathway.get("groups")).extracting(group -> group.get("label").asString()).containsExactly("Core", "Electives: choose 1");
        assertThat(pathway.get("minimumCredits").decimalValue()).isEqualByComparingTo("6");
        assertThat(count("pathway_group")).as("no group was made on top of the export's").isEqualTo(2);
        UUID core = idOf("pathway_group", "label", "Core");
        assertThat(inTenant(() -> audit.forEntity(core)).get(0).userId()).isNull();
    }

    @Test
    void aGroupThatChangedIsRetiredAndAddedAgainAndAnUnchangedOneIsLeftAlone() {
        export.program("P1", "Fictional counseling program")
                .course("C1", "P1", "COUN 600", "2026-27", "3", true)
                .course("C2", "P1", "COUN 650", "2026-27", "3", false)
                .course("C3", "P1", "COUN 660", "2026-27", "3", false)
                .group("G2", "P1", "2026-27", "Electives", "CHOOSE_COUNT", 1, "C2", "C3").write();
        sync(sourceId);

        export.exportId("export-2").generatedAt("2026-11-29T02:00:00Z").write();
        JsonNode same = sync(sourceId);
        assertThat(counts(same).get("groupsUnchanged").asInt()).isEqualTo(1);
        assertThat(count("pathway_group")).isEqualTo(1);

        export.clear().exportId("export-3").generatedAt("2026-11-30T02:00:00Z").mode("DELTA")
                .group("G2", "P1", "2026-27", "Electives", "CHOOSE_COUNT", 2, "C2", "C3").write();
        JsonNode changed = sync(sourceId);

        assertThat(counts(changed).get("groupsReplaced").asInt()).isEqualTo(1);
        assertThat(count("pathway_group")).as("the old group stays on record").isEqualTo(2);
        assertThat(count("pathway_group_retirement")).isEqualTo(1);
        UUID program = idOf("program", "name", "Fictional counseling program");
        var pathway = read(mvc.get().uri("/api/v1/programs/" + program + "/pathway").with(user(t.admin())).exchange());
        assertThat(pathway.get("groups")).hasSize(1);
        assertThat(pathway.get("groups").get(0).get("minCount").asInt()).isEqualTo(2);
        assertThat(count("external_ref", "kind = 'PATHWAY_GROUP' AND external_id = 'G2'")).isEqualTo(2);
    }

    @Test
    void aGroupThatAsksForMoreCoursesThanItHasRefusesTheExport() {
        export.program("P1", "Fictional counseling program").course("C1", "P1", "COUN 600", "2026-27", "3", true)
                .group("G1", "P1", "2026-27", "Electives", "CHOOSE_COUNT", 3, "C1").write();

        assertFailed(sync(sourceId), "cannot ask for 3 of 1 courses");
        assertNothingWasApplied();
    }

    @Test
    void theSampleOfTheOperationsGuideIsAValidExport() throws IOException {
        Path sample = Path.of("..", "docs", "samples", "academic-export");
        Files.createDirectories(folder.resolve("docs"));
        Files.copy(sample.resolve("docs/coun600-syllabus.txt"), folder.resolve("docs/coun600-syllabus.txt"));
        Files.writeString(folder.resolve("manifest.json"), Files.readString(sample.resolve("manifest.json"))
                .replace("00000000-0000-0000-0000-000000000000", sourceId.toString()));

        JsonNode sync = sync(sourceId);

        assertThat(sync.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(counts(sync).get("programsCreated").asInt()).isEqualTo(1);
        assertThat(counts(sync).get("coursesCreated").asInt()).isEqualTo(3);
        assertThat(counts(sync).get("groupsCreated").asInt()).isEqualTo(2);
        assertThat(counts(sync).get("documentsStored").asInt()).isEqualTo(1);
        assertThat(Files.readString(sample.resolve("docs/coun600-syllabus.txt"))).startsWith("Fictional. Prototype data.");
    }

    @Test
    void aSecondSyncCannotBeQueuedWhileOneIsWaiting() {
        assertThat(post("/api/v1/academic-sources/" + sourceId + "/sync", null)).hasStatus(202);

        assertThat(post("/api/v1/academic-sources/" + sourceId + "/sync", null)).hasStatus(409);
    }
}
