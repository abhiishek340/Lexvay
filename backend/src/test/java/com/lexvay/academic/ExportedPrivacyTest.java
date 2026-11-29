package com.lexvay.academic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.lexvay.assessment.AbstractAssessmentTest;
import com.lexvay.assessment.AssessmentFixtures;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * The privacy screen applies to the documents of an academic export as to an upload (PRIV-1): the rest of the export still
 * applies, and a held document is reported by its id and its rule codes, never by what matched.
 */
class ExportedPrivacyTest extends AbstractAcademicTest {

    static final String ROSTER = """
            Fictional. Prototype data. COUN 650 grade report for the ethics practicum.
            Student   Grade   Hours completed
            Jennifer Alvarez   A   120
            """;

    @Test
    void aHeldExportDocumentIsReportedByIdAndTheRestOfTheExportApplies() {
        var folder = newFolder();
        UUID sourceId = createDropSource(folder);
        new ExportFolder(folder, json, sourceId)
                .program("P1", "Fictional counseling program", AssessmentFixtures.LICENSE)
                .course("C1", "P1", "COUN 605", "2026-27", "3", true)
                .document("D1", 1, "docs/coun605.txt", "SYLLABUS", "course", "C1", AbstractAssessmentTest.SYLLABUS_605)
                .document("D2", 1, "docs/grades.txt", "HANDBOOK", "program", "P1", ROSTER).write();

        JsonNode sync = sync(sourceId);

        assertThat(sync.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(sync.toString()).doesNotContain("Jennifer Alvarez");
        UUID program = inTenant(() -> jdbc.sql("SELECT id FROM program").query(UUID.class).single());
        JsonNode documents = read(mvc.get().uri("/api/v1/programs/" + program + "/documents").with(user(t.admin())).exchange());
        assertThat(documents).hasSize(2);
        for (JsonNode document : documents) {
            boolean grades = document.get("filename").asString().equals("grades.txt");
            assertThat(document.get("privacy").isNull()).as(document.get("filename").asString()).isEqualTo(!grades);
            if (grades) {
                assertThat(document.get("privacy").get("kind").asString()).isEqualTo("SCREEN_FLAGGED");
                assertThat(document.get("privacy").get("reasons").toString()).contains("ROSTER_HEADING").doesNotContain("Alvarez");
                assertThat(actions(UUID.fromString(document.get("id").asString()))).contains("DOCUMENT_PRIVACY_FLAGGED");
            }
        }
    }
}
