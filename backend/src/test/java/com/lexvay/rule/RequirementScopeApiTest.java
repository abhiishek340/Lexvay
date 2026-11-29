package com.lexvay.rule;

import static com.lexvay.assessment.AssessmentFixtures.scoped;
import static com.lexvay.common.TestCsrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.lexvay.assessment.AbstractAssessmentTest;
import com.lexvay.assessment.AssessmentFixtures;
import com.lexvay.common.TenantContext;
import com.lexvay.determination.VersionsHash;
import com.lexvay.document.FileType;
import com.lexvay.document.NoOcrEngine;
import com.lexvay.document.TextExtractor;
import com.lexvay.review.ReviewFixtures;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/**
 * LAW-3: what a requirement is (program education, a condition on the applicant, something after the degree, something outside what
 * evidence can show) decides whether it is assessed. A list is approved only with a scope and a citation on every requirement, and
 * only program education is mapped, shown on coverage, counted by the signing gate and the work queue, or checked by the manifest.
 */
class RequirementScopeApiTest extends AbstractAssessmentTest {

    static final String POST_DEGREE = "POST_DEGREE";
    static final String APPLICANT = "APPLICANT_CONDITION";
    static final String OUTSIDE = "OUTSIDE_EVIDENCE_SCOPE";

    @Autowired JdbcClient jdbc;

    private MvcTestResult approve(UUID ruleVersionId) {
        return mvc.post().uri("/api/v1/rule-versions/" + ruleVersionId + "/requirements/approve").with(user(t.reviewer())).with(csrf()).exchange();
    }

    private MvcTestResult replace(UUID ruleVersionId, String body) {
        return mvc.put().uri("/api/v1/rule-versions/" + ruleVersionId + "/requirements").with(user(t.reviewer())).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(body).exchange();
    }

    private static Map<String, Object> unscoped(Map<String, Object> requirement) {
        var m = new HashMap<>(requirement);
        m.put("scope", null);
        m.put("scope_basis", null);
        return m;
    }

    /**
     * A synthetic list shaped like Utah's 58-60-405(1): two requirements about the degree, then an examination, a background check and
     * 1,200 supervised hours that come after it (POST_DEGREE), the condition on the applicant that defines an equivalent field of study,
     * and a fee, which no curriculum could show. The hours are numeric, so a system that ignored scope would run the rules engine on them.
     */
    private String utahShapedList() {
        return fx.requirements("UT", List.of(
                AssessmentFixtures.numeric("NUMERIC", "TOTAL_CREDITS", ">=", 60, "a graduate degree of at least 60 semester credit hours"),
                AssessmentFixtures.subject("Ethics", "coursework in professional ethics and legal standards"),
                scoped(AssessmentFixtures.specific("Examination", "a passing score on the national counselor examination"),
                        POST_DEGREE, "58-60-405(1)(e): the examination is taken after the degree"),
                scoped(AssessmentFixtures.specific("Background check", "a criminal background check of the applicant"),
                        POST_DEGREE, "58-60-405(1)(f): checked when the applicant applies"),
                scoped(AssessmentFixtures.numeric("SUPERVISED_HOURS", "INTERNSHIP_HOURS", ">=", 1200, "1,200 hours of direct client care after the degree"),
                        POST_DEGREE, "58-60-405(1)(d): hours worked after the degree"),
                scoped(AssessmentFixtures.specific("Equivalent field", "a pass on the national counselor examination defines an equivalent field of study"),
                        APPLICANT, "R156-60e: a condition on the applicant's record"),
                scoped(AssessmentFixtures.specific("Fee", "payment of the application fee"), OUTSIDE, "58-60-405(1)(a): an administrative step")));
    }

    private UUID utahProgram() {
        UUID programId = fx.program(t, List.of("UT"));
        UUID cv605 = fx.course(t, programId, "COUN 605", true);
        UUID syllabus = fx.document(t, programId, "coun605.txt", "SYLLABUS", cv605, SYLLABUS_605);
        UUID plan = fx.document(t, programId, "degree-plan.txt", "DEGREE_PLAN", null, DEGREE_PLAN);
        assertThat(fx.fact(t, programId, "TOTAL_CREDITS", "60", plan, 1, "a total of 60 semester credit hours")).hasStatus(201);
        fx.fakeScript("MATCH:UT-2", fx.matchOutput("EVIDENCE_FOUND", syllabus, 1, "ACA Code of Ethics", "Names the code."));
        // What a model would answer if it were asked about the conditions after the degree: found, on a passage about something else.
        for (String ref : List.of("UT-3", "UT-4", "UT-6", "UT-7")) {
            fx.fakeScript("MATCH:" + ref, fx.matchOutput("EVIDENCE_FOUND", syllabus, 1, "ACA Code of Ethics", "Looks like it."));
        }
        return programId;
    }

    @Test
    void aListIsApprovedOnlyWhenEveryRequirementHasAScopeAndItsCitation() throws Exception {
        UUID id = fx.ruleVersion(t, "UT", "Demo rule set Utah unscoped", "Fictional rule.", fx.requirements("UT", List.of(
                AssessmentFixtures.subject("Ethics", "coursework in professional ethics"),
                unscoped(AssessmentFixtures.subject("Growth", "coursework in human growth")),
                scoped(AssessmentFixtures.subject("Diagnosis", "coursework in diagnosis"), "POST_DEGREE", null))));

        var refused = approve(id);
        assertThat(refused).hasStatus(409);
        assertThat(fx.read(refused).get("detail").asString()).contains("UT-2", "UT-3").doesNotContain("UT-1");
        assertThat(fx.read(mvc.get().uri("/api/v1/rule-versions/" + id).with(user(t.reviewer())).exchange()).get("approval").isNull())
                .as("nothing was approved").isTrue();
        assertThatThrownBy(() -> TenantContext.runAs(t.tenantId(), () -> jdbc.sql(
                "UPDATE rule_version SET requirements_approved_by = :u, requirements_approved_at = now() WHERE id = :id")
                .param("u", t.reviewer().id()).param("id", id).update()))
                .as("the database refuses it too").hasMessageContaining("needs a scope and its citation");

        var listed = fx.read(mvc.get().uri("/api/v1/rule-versions/" + id + "/requirements").with(user(t.reviewer())).exchange()).get("requirements");
        assertThat(listed.get(0).get("scope").asString()).as("the model's proposal is stored for a person to confirm").isEqualTo("PROGRAM_EDUCATION");
        assertThat(listed.get(1).get("scope").isNull()).isTrue();
        assertThat(listed.get(2).get("scope").asString()).isEqualTo(POST_DEGREE);
        assertThat(listed.get(2).get("scopeBasis").isNull()).isTrue();

        var corrected = replace(id, fx.requirements("UT", List.of(
                AssessmentFixtures.subject("Ethics", "coursework in professional ethics"),
                AssessmentFixtures.subject("Growth", "coursework in human growth"),
                scoped(AssessmentFixtures.subject("Diagnosis", "coursework in diagnosis"), POST_DEGREE, "R156-60: after the degree"))));
        assertThat(corrected).hasStatus(200);
        assertThat(fx.read(corrected).get("requirements").get(2).get("scope").asString()).isEqualTo(POST_DEGREE);
        assertThat(approve(id)).hasStatus(200);
        var approvedEntry = TenantContext.runAs(t.tenantId(), () -> jdbc.sql(
                "SELECT detail->>'assessedCount' FROM audit_log WHERE entity_id = :id AND action = 'REQUIREMENTS_APPROVED'")
                .param("id", id).query(String.class).single());
        assertThat(approvedEntry).as("the approval says how many are assessed").isEqualTo("2");
    }

    @Test
    void anUnknownScopeIsRefusedAndABlankCitationIsNoCitation() throws Exception {
        UUID id = fx.ruleVersion(t, "UT", "Demo rule set Utah unknown scope", "Fictional rule.", fx.requirements("UT", List.of(
                AssessmentFixtures.subject("Ethics", "coursework in professional ethics"))));

        var unknown = replace(id, fx.requirements("UT", List.of(scoped(AssessmentFixtures.subject("Ethics", "coursework in ethics"), "LATER", "x"))));
        assertThat(unknown).hasStatus(400);
        assertThat(fx.read(unknown).get("detail").asString()).contains("requirements[0].scope is not one of the allowed values");

        var blank = replace(id, fx.requirements("UT", List.of(scoped(AssessmentFixtures.subject("Ethics", "coursework in ethics"), "PROGRAM_EDUCATION", "  "))));
        assertThat(blank).hasStatus(200);
        assertThat(fx.read(blank).get("requirements").get(0).get("scopeBasis").isNull()).isTrue();
        assertThat(approve(id)).hasStatus(409);
    }

    @Test
    void aListWithNothingToAssessIsNotApproved() throws Exception {
        UUID id = fx.ruleVersion(t, "UT", "Demo rule set Utah nothing to assess", "Fictional rule.", fx.requirements("UT", List.of(
                scoped(AssessmentFixtures.specific("Examination", "a passing examination score"), POST_DEGREE, "after the degree"),
                scoped(AssessmentFixtures.specific("Fee", "the fee"), OUTSIDE, "administrative"))));

        var refused = approve(id);

        assertThat(refused).hasStatus(409);
        assertThat(fx.read(refused).get("detail").asString()).contains("nothing to assess");
    }

    @Test
    void conditionsAfterTheDegreeGetNoMappingsAndNeverGateSigning() throws Exception {
        UUID programId = utahProgram();
        UUID ruleVersionId = fx.approvedRuleVersion(t, "UT", "Demo rule set Utah 58-60-405 shape", "Fictional rule shaped like a licensing act.", utahShapedList());

        UUID assessmentId = fx.runAssessment(t, programId);

        JsonNode mappings = fx.mappings(t, assessmentId, "UT");
        assertThat(mappings).extracting(m -> m.get("requirement").get("ref").asString()).as("only the degree is mapped").containsExactly("UT-1", "UT-2");
        assertThat(fake.callCount(com.lexvay.llm.LlmPurpose.MATCH_EVIDENCE)).as("the model is asked once, about ethics").isEqualTo(1);
        assertThat(fx.assessment(t, assessmentId).get("jurisdictions").get(0).get("total").asInt()).isEqualTo(2);

        var view = fx.read(mvc.get().uri("/api/v1/assessments/" + assessmentId + "/mappings?jurisdiction=UT").with(user(t.reviewer())).exchange());
        assertThat(view.get("notAssessed")).extracting(n -> n.get("ref").asString()).containsExactly("UT-3", "UT-4", "UT-5", "UT-6", "UT-7");
        JsonNode examination = view.get("notAssessed").get(0);
        assertThat(examination.get("jurisdiction").asString()).isEqualTo("UT");
        assertThat(examination.get("scope").asString()).isEqualTo(POST_DEGREE);
        assertThat(examination.get("scopeLabel").asString()).isEqualTo("After the degree");
        assertThat(examination.get("scopeBasis").asString()).isEqualTo("58-60-405(1)(e): the examination is taken after the degree");
        assertThat(view.get("notAssessed")).extracting(n -> n.get("scopeLabel").asString())
                .containsExactly("After the degree", "After the degree", "After the degree", "Applicant condition", "Outside what evidence can show");

        var coverage = fx.read(mvc.get().uri("/api/v1/programs/" + programId + "/coverage?jurisdiction=UT").with(user(t.reviewer())).exchange());
        assertThat(coverage.get("requirements")).extracting(r -> r.get("ref").asString()).containsExactly("UT-1", "UT-2");

        var manifest = fx.read(mvc.get().uri("/api/v1/programs/" + programId + "/evidence-manifest").with(user(t.signer())).exchange());
        assertThat(manifest.toString()).as("no gap is listed for the hours after the degree").doesNotContain("UT-5").doesNotContain("UT-3");

        var early = new ReviewFixtures(mvc, json, fx).sign(t.signer(), programId, "UT", "DOES_NOT_MEET");
        assertThat(early).hasStatus(409);
        assertThat(fx.read(early).get("detail").asString()).as("two requirements wait for a decision, not seven").contains("2 of 2");

        var rf = new ReviewFixtures(mvc, json, fx);
        assertThat(rf.review(t.reviewer(), UUID.fromString(fx.mappingFor(mappings, "UT-1").get("id").asString()), "ACCEPTED", null)).hasStatus(201);
        assertThat(rf.review(t.reviewer(), UUID.fromString(fx.mappingFor(mappings, "UT-2").get("id").asString()), "ACCEPTED", null)).hasStatus(201);
        var queue = fx.read(mvc.get().uri("/api/v1/work-queue").with(user(t.signer())).exchange()).get("items");
        assertThat(queue).as("the two decided requirements are all the gate waits for").anyMatch(i -> i.get("kind").asString().equals("READY_TO_SIGN"));

        var signed = rf.sign(t.signer(), programId, "UT", "MEETS");
        assertThat(signed).hasStatus(201);
        JsonNode determination = fx.read(signed);
        assertThat(determination.get("ruleVersionId").asString()).as("the rule version carries the scopes").isEqualTo(ruleVersionId.toString());
        List<UUID> courseVersions = determination.get("courseVersionIds").valueStream().map(n -> UUID.fromString(n.asString())).toList();
        List<UUID> pathwayGroups = determination.get("pathwayGroupIds").valueStream().map(n -> UUID.fromString(n.asString())).toList();
        assertThat(determination.get("versionsHash").asString()).as("the scope is in the rule version, so the hash is the one it always was")
                .isEqualTo(VersionsHash.compute(ruleVersionId, courseVersions, pathwayGroups));

        UUID determinationId = UUID.fromString(determination.get("id").asString());
        var requested = mvc.post().uri("/api/v1/determinations/" + determinationId + "/report").with(user(t.signer())).with(csrf()).exchange();
        UUID reportId = UUID.fromString(fx.read(requested).get("reportId").asString());
        runner.runPending();
        byte[] pdf = mvc.get().uri("/api/v1/reports/" + reportId).with(user(t.reviewer())).exchange().getResponse().getContentAsByteArray();
        String text = new TextExtractor(new NoOcrEngine(), 200, TextExtractor.DEFAULT_PDF_MEMORY).extract(FileType.PDF, pdf).stream().map(p -> p.text()).collect(Collectors.joining("\n"));
        assertThat(text).contains("Requirements assessed: 2", "Requirements not assessed: 5", "Not assessed by this determination")
                .contains("UT-3  Examination", "Scope: After the degree", "Basis: 58-60-405(1)(e): the examination is taken after the degree",
                        "UT-5  INTERNSHIP_HOURS", "Scope: Applicant condition", "Scope: Outside what evidence can show")
                .doesNotContainIgnoringCase("compliant");
        assertThat(text.split("Finding \\(proposed by software\\)", -1)).as("findings for the two assessed requirements only").hasSize(3);
    }

    @Test
    void theDatabaseRefusesAMappingForARequirementThatIsNotAssessed() throws Exception {
        UUID programId = utahProgram();
        fx.approvedRuleVersion(t, "UT", "Demo rule set Utah trigger", "Fictional rule.", utahShapedList());
        UUID assessmentId = fx.runAssessment(t, programId);
        UUID jurisdictionId = TenantContext.runAs(t.tenantId(), () ->
                jdbc.sql("SELECT id FROM jurisdiction WHERE code = 'UT'").query(UUID.class).single());
        UUID examination = TenantContext.runAs(t.tenantId(), () ->
                jdbc.sql("SELECT id FROM requirement WHERE ref = 'UT-3' AND tenant_id = :t").param("t", t.tenantId()).query(UUID.class).single());

        assertThatThrownBy(() -> TenantContext.runAs(t.tenantId(), () -> jdbc.sql(
                "INSERT INTO mapping (tenant_id, assessment_id, requirement_id, jurisdiction_id, finding, method, rationale) "
                        + "VALUES (:t, :a, :r, :j, 'EVIDENCE_MISSING', 'MATCH', 'Nothing found.')")
                .param("t", t.tenantId()).param("a", assessmentId).param("r", examination).param("j", jurisdictionId).update()))
                .hasMessageContaining("is not program education is not assessed and gets no mapping");
    }

    @Test
    void aRevisionThatMovesARequirementOutOfProgramEducationIsNotMappedAgainAndTheDiffNamesTheChange() throws Exception {
        var rf = new ReviewFixtures(mvc, json, fx);
        var s = rf.californiaScenario(t, "scope");
        rf.decideAll(t, s);

        String revised = fx.requirements("CA", List.of(
                AssessmentFixtures.numeric("NUMERIC", "TOTAL_CREDITS", ">=", 60, "at least 60 semester hours"),
                scoped(AssessmentFixtures.specific("Telehealth", "training in telehealth practice"), POST_DEGREE, "R156: taken after the degree"),
                AssessmentFixtures.subject("Ethics", "coursework in professional ethics and legal standards")));
        fake.script("EXTRACT:Demo rule set California scope rev 2", revised);
        var created = mvc.post().uri("/api/v1/rule-versions").with(user(t.contributor())).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("jurisdiction", "CA", "licenseType", AssessmentFixtures.LICENSE,
                        "label", "Demo rule set California scope rev 2", "sourceUrl", "https://example.invalid/ca-rev-2",
                        "effectiveFrom", LocalDate.of(2027, 1, 1).toString(), "legalStatus", "IN_FORCE", "datesBasis", "Fictional test data",
                        "text", "Fictional revised rule text", "supersedesId", s.ruleVersionId().toString()))).exchange();
        assertThat(created).hasStatus(202);
        UUID revision = UUID.fromString(fx.read(created).get("ruleVersionId").asString());
        runner.runPending();

        var diff = fx.read(mvc.get().uri("/api/v1/rule-versions/" + revision + "/diff").with(user(t.reviewer())).exchange());
        JsonNode telehealth = diff.get("requirements").get(1);
        assertThat(telehealth.get("status").asString()).isEqualTo("CHANGED");
        assertThat(telehealth.get("changes")).extracting(JsonNode::asString).containsExactly("SCOPE", "SCOPE_BASIS");

        UUID eventId = UUID.fromString(fx.read(mvc.get().uri("/api/v1/change-events").with(user(t.reviewer())).exchange()).get(0).get("id").asString());
        assertThat(approve(revision)).hasStatus(200);
        assertThat(mvc.post().uri("/api/v1/change-events/" + eventId + "/rerun").with(user(t.reviewer())).with(csrf()).exchange()).hasStatus(202);
        runner.runPending();

        var view = fx.read(mvc.get().uri("/api/v1/assessments/" + s.assessmentId() + "/mappings?jurisdiction=CA").with(user(t.reviewer())).exchange());
        assertThat(view.get("mappings")).extracting(m -> m.get("requirement").get("ref").asString()).containsExactly("CA-1", "CA-3");
        assertThat(view.get("mappings")).allSatisfy(m -> assertThat(m.get("ruleVersionId").asString()).isEqualTo(revision.toString()));
        assertThat(view.get("notAssessed")).extracting(n -> n.get("ref").asString()).containsExactly("CA-2");
    }
}
