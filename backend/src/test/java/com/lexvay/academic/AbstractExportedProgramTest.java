package com.lexvay.academic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.lexvay.assessment.AbstractAssessmentTest;
import com.lexvay.assessment.AssessmentFixtures;
import com.lexvay.llm.FakeLlmClient;
import com.lexvay.llm.LlmClient;
import com.lexvay.review.ReviewFixtures;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/**
 * A program an academic export brought in, with a rule for Utah and a fake model scripted to find evidence in the syllabi of
 * two of its courses, and exports that withdraw what the institution lists in {@code deletedIds}. The content is fictional.
 */
abstract class AbstractExportedProgramTest extends AbstractAcademicTest {

    protected static final String ADDICTIONS_QUOTE = "the etiology of substance use disorders, screening and assessment of addictions,\n"
            + "and evidence-based treatment of addictive behaviors";
    protected static final String ETHICS_QUOTE = "legal standards, confidentiality, duty to warn,\nand professional identity of clinical mental health counselors.";

    @Autowired LlmClient llm;
    protected FakeLlmClient fake;
    protected AssessmentFixtures fx;
    protected ReviewFixtures reviews;
    protected Path folder;
    protected UUID sourceId;
    protected ExportFolder export;
    protected int exports;
    protected UUID lastAssessment;

    @BeforeEach
    void setUp() {
        fake = (FakeLlmClient) llm;
        runner.runPending();
        fake.reset();
        fx = new AssessmentFixtures(mvc, json, runner, fake);
        reviews = new ReviewFixtures(mvc, json, fx);
        folder = newFolder();
        sourceId = createDropSource(folder);
        export = new ExportFolder(folder, json, sourceId);
    }

    /**
     * The first export: a program, two required courses in a "Core" group, two electives of "choose 2 of 2", and the
     * syllabi of the first two courses. Brought in, a state added, and a rule for it approved with two requirements.
     */
    protected UUID exportedProgram() {
        export.program("P1", "Fictional counseling program", AssessmentFixtures.LICENSE)
                .course("C1", "P1", "COUN 605", "2026-27", "3", true)
                .course("C2", "P1", "COUN 650", "2026-27", "3", true)
                .course("C3", "P1", "COUN 655", "2026-27", "3", false)
                .course("C4", "P1", "COUN 645", "2026-27", "3", false)
                .group("G1", "P1", "2026-27", "Core", "ALL_OF", null, "C1", "C2")
                .group("G2", "P1", "2026-27", "Electives: choose 2", "CHOOSE_COUNT", 2, "C3", "C4")
                .document("D1", 1, "docs/coun605.txt", "SYLLABUS", "course", "C1", AbstractAssessmentTest.SYLLABUS_605)
                .document("D2", 1, "docs/coun650.txt", "SYLLABUS", "course", "C2", AbstractAssessmentTest.SYLLABUS_650).write();
        assertThat(sync(sourceId).get("status").asString()).isEqualTo("COMPLETED");
        UUID program = idOf("program", "name", "Fictional counseling program");
        fx.approvedRuleVersion(t, "UT", "Demo rule set Utah exported", "Fictional.", fx.requirements("UT", List.of(
                AssessmentFixtures.subject("Addictions", "coursework in addictions and substance use disorders"),
                AssessmentFixtures.subject("Ethics", "coursework in professional ethics and legal standards"))));
        return program;
    }

    protected void addState(UUID program) {
        var added = post("/api/v1/programs/" + program + "/jurisdictions", Map.of("jurisdiction", "UT"));
        assertThat(added).hasStatus(201);
    }

    protected UUID idOf(String table, String column, String value) {
        return inTenant(() -> jdbc.sql("SELECT id FROM " + table + " WHERE " + column + " = :value").param("value", value)
                .query(UUID.class).single());
    }

    /** Scripts what the model says when it is shown the syllabus of COUN 650 and COUN 605, and assesses. */
    protected JsonNode assess(UUID program, String ref) {
        fake.script("MATCH:UT-1", fx.matchOutput("EVIDENCE_FOUND", idOf("document", "filename", "coun650.txt"), 1, ADDICTIONS_QUOTE,
                "The course covers addictions directly."));
        fake.script("MATCH:UT-2", fx.matchOutput("EVIDENCE_FOUND", idOf("document", "filename", "coun605.txt"), 1, ETHICS_QUOTE,
                "The course covers ethics directly."));
        lastAssessment = fx.runAssessment(t, program);
        return fx.mappingFor(fx.mappings(t, lastAssessment, "UT"), ref);
    }

    /** The decision a reviewer makes on the requirement {@code ref} of the last assessment. */
    protected void review(String ref, String kind, String note) {
        JsonNode mapping = fx.mappingFor(fx.mappings(t, lastAssessment, "UT"), ref);
        assertThat(reviews.review(t.reviewer(), UUID.fromString(mapping.get("id").asString()), kind, note)).hasStatus(201);
    }

    /** Signs Utah for the program; the determination as the program lists it. */
    protected JsonNode sign(UUID program, String outcome) {
        assertThat(reviews.sign(t.signer(), program, "UT", outcome)).hasStatus(201);
        return determinations(program).get(0);
    }

    /** Accepts both findings of the last assessment and signs "meets". */
    protected JsonNode signAcceptedAssessment(UUID program) {
        review("UT-1", "ACCEPTED", null);
        review("UT-2", "ACCEPTED", null);
        return sign(program, "MEETS");
    }

    protected JsonNode determinations(UUID program) {
        return fx.read(mvc.get().uri("/api/v1/programs/" + program + "/determinations").with(user(t.reviewer())).exchange());
    }

    /** A delta export, written next to the first, that withdraws these ids; the sync is run. */
    protected JsonNode withdraw(String... ids) {
        export.clear().exportId("export-" + (++exports + 1)).generatedAt("2026-12-0" + (exports + 1) + "T02:00:00Z").mode("DELTA");
        for (String id : ids) {
            export.deleted(id);
        }
        export.write();
        JsonNode sync = sync(sourceId);
        assertThat(sync.get("status").asString()).isEqualTo("COMPLETED");
        return sync;
    }
}
