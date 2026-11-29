package com.lexvay.evidencepackage;

import static org.assertj.core.api.Assertions.assertThat;

import com.lexvay.assessment.AbstractAssessmentTest;
import com.lexvay.assessment.AssessmentFixtures;
import com.lexvay.common.TestCsv;
import com.lexvay.review.ReviewFixtures;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/** LAW-3: the package of a determination lists the requirements it did not assess, with their scope and citation, in determination.json. */
class PackageNotAssessedTest extends AbstractAssessmentTest {

    @Test
    void determinationJsonListsWhatWasNotAssessedAndRequirementsCsvHoldsOnlyWhatWas() throws Exception {
        var rf = new ReviewFixtures(mvc, json, fx);
        UUID programId = fx.program(t, List.of("CA"));
        UUID cv605 = fx.course(t, programId, "COUN 605", true);
        UUID syllabus = fx.document(t, programId, "coun605.txt", "SYLLABUS", cv605, SYLLABUS_605);
        UUID plan = fx.document(t, programId, "degree-plan.txt", "DEGREE_PLAN", null, DEGREE_PLAN);
        assertThat(fx.fact(t, programId, "TOTAL_CREDITS", "60", plan, 1, "a total of 60 semester credit hours")).hasStatus(201);
        fx.approvedRuleVersion(t, "CA", "Demo rule set California scoped package", "Fictional CA rule.", fx.requirements("CA", List.of(
                AssessmentFixtures.numeric("NUMERIC", "TOTAL_CREDITS", ">=", 60, "at least 60 semester hours"),
                AssessmentFixtures.scoped(AssessmentFixtures.specific("Examination", "a passing score on the national examination"),
                        "POST_DEGREE", "Section 5: taken after the degree"),
                AssessmentFixtures.subject("Ethics", "coursework in professional ethics and legal standards"))));
        fx.fakeScript("MATCH:CA-3", fx.matchOutput("EVIDENCE_FOUND", syllabus, 1, "ACA Code of Ethics", "Names the code only."));
        UUID assessmentId = fx.runAssessment(t, programId);
        JsonNode mappings = fx.mappings(t, assessmentId, "CA");
        for (String ref : List.of("CA-1", "CA-3")) {
            assertThat(rf.review(t.reviewer(), UUID.fromString(fx.mappingFor(mappings, ref).get("id").asString()), "ACCEPTED", null)).hasStatus(201);
        }
        UUID determinationId = UUID.fromString(fx.read(rf.sign(t.signer(), programId, "CA", "MEETS")).get("id").asString());
        var packages = new PackageFixtures(mvc, json, runner);
        packages.readyReport(t.signer(), determinationId);
        UUID packageId = packages.acceptedPackage(t.signer(), determinationId);
        runner.runPending();

        MvcTestResult download = packages.file(t.reviewer(), packageId);
        assertThat(download).hasStatus(200);
        Map<String, byte[]> entries = PackageFixtures.unzip(download.getResponse().getContentAsByteArray());
        packages.checkedManifest(entries);

        JsonNode determination = json.readTree(entries.get("determination.json"));
        assertThat(determination.get("notAssessed")).hasSize(1);
        JsonNode examination = determination.get("notAssessed").get(0);
        assertThat(examination.get("ref").asString()).isEqualTo("CA-2");
        assertThat(examination.get("title").asString()).isEqualTo("Examination");
        assertThat(examination.get("text").asString()).isEqualTo("a passing score on the national examination");
        assertThat(examination.get("scope").asString()).isEqualTo("POST_DEGREE");
        assertThat(examination.get("scopeLabel").asString()).isEqualTo("After the degree");
        assertThat(examination.get("scopeBasis").asString()).isEqualTo("Section 5: taken after the degree");
        List<List<String>> requirements = TestCsv.parse(new String(entries.get("requirements.csv"), StandardCharsets.UTF_8));
        assertThat(requirements).extracting(r -> r.get(0)).containsExactly("Requirement", "CA-1", "CA-3");
        assertThat(new String(entries.get("README.txt"), StandardCharsets.UTF_8)).contains("were not assessed");
    }
}
