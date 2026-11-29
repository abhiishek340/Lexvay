package com.lexvay.academic;

import static com.lexvay.common.TestCsrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.lexvay.assessment.MappingProducer;
import com.lexvay.assessment.match.PassageSearch;
import com.lexvay.common.CountingDataSource;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

/**
 * An exported program is assessed safely (AC-2b): it needs a target state, and what the institution withdrew is never
 * evidence. For each kind of withdrawal, an export that withdraws it and then a new assessment show the effect, and what
 * was signed before stays as it was (product rule 6).
 */
@Import(CountingDataSource.Config.class)
class ExportedAssessmentTest extends AbstractExportedProgramTest {

    @Autowired DataSource dataSource;
    @Autowired MappingProducer producer;
    @Autowired PassageSearch search;

    @Test
    void anExportedProgramHasNoTargetStateUntilAnAdministratorAddsOne() {
        UUID program = exportedProgram();

        var refused = mvc.post().uri("/api/v1/programs/" + program + "/assessments").with(user(t.reviewer())).with(csrf()).exchange();
        assertThat(refused).hasStatus(409);
        assertThat(fx.read(mvc.get().uri("/api/v1/programs/" + program).with(user(t.admin())).exchange()).get("jurisdictions")).isEmpty();

        addState(program);

        assertThat(assess(program, "UT-1").get("finding").asString()).isEqualTo("EVIDENCE_FOUND");
    }

    @Test
    void aWithdrawnProgramCannotBeAssessedAgainAndItsAssessmentsStay() {
        UUID program = exportedProgram();
        addState(program);
        assess(program, "UT-1");
        UUID before = lastAssessment;
        withdraw("P1");

        var refused = mvc.post().uri("/api/v1/programs/" + program + "/assessments").with(user(t.reviewer())).with(csrf()).exchange();

        assertThat(refused).hasStatus(409);
        assertThat(fx.read(refused).get("detail").asString()).startsWith("Withdrawn by export export-2 on ");
        JsonNode view = fx.read(mvc.get().uri("/api/v1/programs/" + program).with(user(t.admin())).exchange());
        assertThat(view.get("withdrawn").get("exportId").asString()).isEqualTo("export-2");
        assertThat(view.get("withdrawn").get("at").asString()).isNotBlank();
        assertThat(fx.assessment(t, before).get("status").asString()).isEqualTo("FINISHED");
        assertThat(fx.mappings(t, before, "UT")).hasSize(2);
        assertThat(count("assessment", "program_id = ?", program)).isEqualTo(1);
    }

    @Test
    void aSignedDeterminationKeepsWhatWasSignedThroughEveryKindOfWithdrawal() {
        UUID program = exportedProgram();
        addState(program);
        assess(program, "UT-1");
        JsonNode signedView = signAcceptedAssessment(program);

        withdraw("C2", "D1", "G1", "P1");

        // What was signed never changes (rule 6): the same rule, course and pathway versions and the same hash. Withdrawing
        // the group retires it, and a pathway change reopens the signed determination (AC-1b, D-667), so only its status moves.
        JsonNode after = determinations(program).get(0);
        for (String field : List.of("id", "ruleVersionId", "assessmentId", "outcome", "signedBy", "signedAt", "versionsHash",
                "courseVersionIds", "pathwayGroupIds")) {
            assertThat(after.get(field)).as(field).isEqualTo(signedView.get(field));
        }
        assertThat(signedView.get("status").asString()).isEqualTo("SIGNED");
        assertThat(after.get("status").asString()).isEqualTo("REOPENED");
    }

    @Test
    void aWithdrawnDocumentIsNotSearchedAndItsRequirementHasNoEvidence() {
        UUID program = exportedProgram();
        addState(program);
        assertThat(assess(program, "UT-1").get("finding").asString()).isEqualTo("EVIDENCE_FOUND");

        withdraw("D2");
        JsonNode mapping = assess(program, "UT-1");

        assertThat(mapping.get("finding").asString()).isEqualTo("EVIDENCE_MISSING");
        assertThat(mapping.get("rationale").asString()).isEqualTo("No candidate passages found in the program's documents");
        assertThat(assess(program, "UT-2").get("finding").asString()).as("another document is read as before").isEqualTo("EVIDENCE_FOUND");
        JsonNode documents = fx.read(mvc.get().uri("/api/v1/programs/" + program + "/documents").with(user(t.admin())).exchange());
        assertThat(documents).extracting(d -> d.get("filename").asString() + ":" + !d.get("withdrawn").isNull())
                .containsExactlyInAnyOrder("coun605.txt:false", "coun650.txt:true");
        JsonNode single = fx.read(mvc.get().uri("/api/v1/documents/" + idOf("document", "filename", "coun650.txt")).with(user(t.admin())).exchange());
        assertThat(single.get("withdrawn").get("exportId").asString()).isEqualTo("export-2");
        assertThat(count("document_page", "document_id = ?", idOf("document", "filename", "coun650.txt"))).as("its pages stay").isEqualTo(1);
    }

    @Test
    void evidenceFromAWithdrawnCourseIsAmbiguousAndNeverFound() {
        UUID program = exportedProgram();
        addState(program);
        assertThat(assess(program, "UT-1").get("finding").asString()).isEqualTo("EVIDENCE_FOUND");

        withdraw("C2");
        JsonNode mapping = assess(program, "UT-1");

        assertThat(mapping.get("finding").asString()).isEqualTo("AMBIGUOUS");
        assertThat(mapping.get("rationale").asString()).contains("Downgraded to ambiguous: Cites COUN 650, withdrawn by export export-2.")
                .contains("the cited course COUN 650 is not on every graduation path");
        assertThat(mapping.get("evidence").isNull()).as("the quote is kept for a person to read").isFalse();
        JsonNode courses = fx.read(mvc.get().uri("/api/v1/programs/" + program + "/courses").with(user(t.admin())).exchange());
        assertThat(courses).extracting(c -> c.get("code").asString() + ":" + !c.get("withdrawn").isNull())
                .containsExactlyInAnyOrder("COUN 605:false", "COUN 650:true", "COUN 655:false", "COUN 645:false");
        assertThat(count("course_version", "course_id = ?", idOf("course", "code", "COUN 650"))).as("its versions stay").isEqualTo(1);
        JsonNode pathway = fx.pathway(t, program);
        assertThat(pathway.get("groups").get(0).get("members")).extracting(m -> m.get("code").asString() + ":" + m.get("onEveryPath").asString())
                .contains("COUN 650:FALSE", "COUN 605:TRUE");
        assertThat(pathway.get("groups").get(0).get("members")).extracting(m -> m.get("code").asString() + ":"
                + (m.get("withdrawn").isNull() ? "-" : m.get("withdrawn").get("exportId").asString() + ":" + !m.get("withdrawn").get("at").asString().isBlank()))
                .contains("COUN 650:export-2:true", "COUN 605:-");
    }

    @Test
    void aGroupThatFallsBelowItsMinimumMakesEveryOtherCoursesEvidenceAmbiguous() {
        UUID program = exportedProgram();
        addState(program);
        assertThat(assess(program, "UT-2").get("finding").asString()).isEqualTo("EVIDENCE_FOUND");

        withdraw("C4");
        JsonNode mapping = assess(program, "UT-2");

        assertThat(mapping.get("finding").asString()).isEqualTo("AMBIGUOUS");
        assertThat(mapping.get("rationale").asString()).contains("Electives: choose 2: COUN 645 withdrawn by an academic export");
        assertThat(fx.pathway(t, program).get("minimumCredits").isNull()).isTrue();
    }

    @Test
    void aWithdrawnPathwayGroupIsRetiredByTheExportWithItsReason() {
        UUID program = exportedProgram();
        UUID core = idOf("pathway_group", "label", "Core");

        JsonNode sync = withdraw("G1");

        assertThat(sync.get("report").get("withdrawn").get(0).get("id").asString()).isEqualTo("G1");
        assertThat(count("pathway_group_retirement", "group_id = ? AND reason LIKE 'Withdrawn by the academic export export-2'", core)).isEqualTo(1);
        assertThat(fx.pathway(t, program).get("groups")).extracting(g -> g.get("label").asString()).doesNotContain("Core");
        var retired = inTenant(() -> audit.forEntity(core)).stream().filter(e -> e.action().equals("PATHWAY_GROUP_RETIRED")).findFirst().orElseThrow();
        assertThat(retired.userId()).isNull();
        assertThat(count("pathway_group", "id = ?", core)).as("the group stays on record").isEqualTo(1);
    }

    @Test
    void aGroupAPersonAlreadyRetiredIsNotRetiredTwice() {
        UUID program = exportedProgram();
        UUID core = idOf("pathway_group", "label", "Core");
        assertThat(fx.retirePathwayGroup(t, core, "The handbook changed")).hasStatus(200);

        withdraw("G1");

        assertThat(count("pathway_group_retirement", "group_id = ?", core)).isEqualTo(1);
        assertThat(count("academic_tombstone", "external_id = 'G1'")).isEqualTo(1);
        assertThat(program).isNotNull();
    }

    @Test
    void aWithdrawalAddsNoStatementToWhatAnAssessmentReads() {
        UUID program = exportedProgram();
        CountingDataSource counter = (CountingDataSource) dataSource;
        long before = statementsOfAnAssessmentRead(counter, program);

        withdraw("C2", "D2", "C4");

        assertThat(statementsOfAnAssessmentRead(counter, program)).as("the withdrawals ride the statements that were already made")
                .isEqualTo(before);
    }

    /** The statements of the reads an assessment makes per requirement: the passage search, and once per run the basis. */
    private long statementsOfAnAssessmentRead(CountingDataSource counter, UUID program) {
        return inTenant(() -> {
            long start = counter.statements();
            search.search(program, "Addictions", "coursework in addictions and substance use disorders", List.of(), 8);
            producer.basis(program);
            return counter.statements() - start;
        });
    }
}
