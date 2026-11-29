package com.lexvay.change;

import static com.lexvay.common.TestCsrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.lexvay.academic.AcademicSource;
import com.lexvay.academic.AcademicSourceKind;
import com.lexvay.academic.AcademicSourceRepository;
import com.lexvay.academic.ExternalRefRepository;
import com.lexvay.academic.RefKind;
import com.lexvay.assessment.AbstractAssessmentTest;
import com.lexvay.assessment.AssessmentFixtures;
import com.lexvay.common.CountingDataSource;
import com.lexvay.common.TenantContext;
import com.lexvay.common.TestTenants;
import com.lexvay.review.ReviewFixtures;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/**
 * A re-run never carries evidence that an academic export withdrew since the finding was made (AC-2b, D-660): a quote from a
 * withdrawn document, or from a document of a withdrawn course, is not EVIDENCE_FOUND in the new rule version, and the
 * decision a person made on the old finding is not carried with it. The check is made by the statement that reads the old
 * mapping, so a re-run makes no statement it did not make before.
 */
@Import(CountingDataSource.Config.class)
class WithdrawnEvidenceRerunTest extends AbstractAssessmentTest {

    static final String ETHICS_QUOTE = "legal standards, confidentiality, duty to warn,\nand professional identity of clinical mental health counselors.";

    @Autowired DataSource dataSource;
    @Autowired AcademicSourceRepository sources;
    @Autowired ExternalRefRepository refs;
    @Autowired JdbcClient jdbc;

    int scenarios;

    /** What a re-run left for the one requirement, and the statements it made. */
    private record Rerun(JsonNode mapping, long statements) {
    }

    /** A program whose ethics requirement is found in the syllabus of COUN 605 and accepted; then {@code withdraw} is applied; then a revised rule is re-run. */
    private Rerun rerun(java.util.function.BiConsumer<UUID, UUID> withdraw) {
        TestTenants.TenantWithUsers tenant = tenants.create("rerun");
        String suffix = "rerun " + ++scenarios;
        UUID programId = fx.program(tenant, List.of("UT"));
        UUID courseVersion = fx.course(tenant, programId, "COUN 605", true);
        UUID syllabus = fx.document(tenant, programId, "coun605.txt", "SYLLABUS", courseVersion, SYLLABUS_605);
        String requirements = fx.requirements("UT", List.of(AssessmentFixtures.subject("Ethics", "coursework in professional ethics and legal standards")));
        UUID first = fx.approvedRuleVersion(tenant, "UT", "Demo rule set Utah " + suffix, "Fictional.", requirements);
        fake.replaceScript("MATCH:UT-1", fx.matchOutput("EVIDENCE_FOUND", syllabus, 1, ETHICS_QUOTE, "Ethics content."));
        UUID assessmentId = fx.runAssessment(tenant, programId);
        JsonNode found = fx.mappingFor(fx.mappings(tenant, assessmentId, "UT"), "UT-1");
        assertThat(found.get("finding").asString()).as(found.get("rationale").asString()).isEqualTo("EVIDENCE_FOUND");
        assertThat(new ReviewFixtures(mvc, json, fx).review(tenant.reviewer(), UUID.fromString(found.get("id").asString()), "ACCEPTED", null)).hasStatus(201);

        withdraw.accept(tenant.tenantId(), syllabus);

        String label = "Demo rule set Utah " + suffix + " rev 2";
        fake.script("EXTRACT:" + label, requirements);
        Map<String, Object> revision = new HashMap<>(Map.of("jurisdiction", "UT", "licenseType", AssessmentFixtures.LICENSE, "label", label,
                "sourceUrl", "https://example.invalid/rev2", "effectiveFrom", LocalDate.of(2027, 1, 1).toString(), "legalStatus", "IN_FORCE",
                "datesBasis", "Fictional test data", "text", "Fictional revised rule text", "supersedesId", first.toString()));
        var created = mvc.post().uri("/api/v1/rule-versions").with(user(tenant.contributor())).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(revision)).exchange();
        assertThat(created).hasStatus(202);
        UUID revised = UUID.fromString(fx.read(created).get("ruleVersionId").asString());
        runner.runPending();
        assertThat(mvc.post().uri("/api/v1/rule-versions/" + revised + "/requirements/approve").with(user(tenant.reviewer())).with(csrf()).exchange()).hasStatus(200);
        UUID event = UUID.fromString(fx.read(mvc.get().uri("/api/v1/change-events").with(user(tenant.reviewer())).exchange()).get(0).get("id").asString());
        assertThat(mvc.post().uri("/api/v1/change-events/" + event + "/rerun").with(user(tenant.reviewer())).with(csrf()).exchange()).hasStatus(202);

        CountingDataSource counter = (CountingDataSource) dataSource;
        long before = counter.statements();
        runner.runPending();
        long statements = counter.statements() - before;
        JsonNode after = fx.mappingFor(fx.mappings(tenant, assessmentId, "UT"), "UT-1");
        assertThat(after.get("ruleVersionId").asString()).isEqualTo(revised.toString());
        return new Rerun(after, statements);
    }

    /** An export that withdrew the record of the kind: the tombstone an export's sync writes, under a source of its own. */
    private void withdraw(UUID tenantId, RefKind kind, UUID entity) {
        TenantContext.runAs(tenantId, () -> {
            UUID source = UUID.randomUUID();
            sources.insert(source, tenantId, "Fictional withdrawing export", AcademicSourceKind.DROP_FOLDER, null, 60,
                    new AcademicSource.Connection("withdrawing", null, null, null, null, null, null), null);
            String externalId = kind + "-" + entity;
            refs.insertRef(tenantId, source, null, new ExternalRefRepository.Ref(kind, externalId, kind == RefKind.DOCUMENT ? 1 : null, entity));
            refs.insertTombstone(tenantId, source, new ExternalRefRepository.Tombstone(kind, externalId, entity), "export-withdrawing");
            return null;
        });
    }

    @Test
    void aFindingWhoseDocumentWasWithdrawnIsNotCarriedAsFoundAndNeitherIsItsDecision() {
        Rerun carried = rerun((tenant, document) -> { });
        Rerun withdrawn = rerun((tenant, document) -> withdraw(tenant, RefKind.DOCUMENT, document));

        assertThat(carried.mapping().get("finding").asString()).as("control: nothing withdrawn").isEqualTo("EVIDENCE_FOUND");
        assertThat(carried.mapping().get("decision").get("kind").asString()).isEqualTo("ACCEPTED");
        assertThat(withdrawn.mapping().get("finding").asString()).isEqualTo("AMBIGUOUS");
        assertThat(withdrawn.mapping().get("rationale").asString()).contains("Downgraded to ambiguous: Cites coun605.txt, withdrawn by export export-withdrawing.");
        assertThat(withdrawn.mapping().get("decision").isNull()).as("a person decides again").isTrue();
        assertThat(withdrawn.mapping().get("evidence").isNull()).as("the quote stays for a person to read").isFalse();
        assertThat(withdrawn.statements()).as("the check rides the statement that reads the mapping").isLessThanOrEqualTo(carried.statements());
    }

    @Test
    void aFindingThatCitesAnOlderVersionOfAWithdrawnDocumentIsNotCarriedAsFound() {
        Rerun carried = rerun((tenant, document) -> { });
        Rerun withdrawn = rerun((tenantId, document) -> TenantContext.runAs(tenantId, () -> {
            UUID source = UUID.randomUUID();
            sources.insert(source, tenantId, "Fictional withdrawing export", AcademicSourceKind.DROP_FOLDER, null, 60,
                    new AcademicSource.Connection("withdrawing", null, null, null, null, null, null), null);
            UUID newer = UUID.randomUUID();
            jdbc.sql("INSERT INTO document (id, tenant_id, program_id, course_version_id, filename, sha256, storage_key, kind) "
                            + "SELECT :newer, tenant_id, program_id, course_version_id, 'coun605-v2.txt', encode(sha256(convert_to('v2', 'UTF8')), 'hex'), "
                            + "storage_key, kind FROM document WHERE id = :document")
                    .param("newer", newer).param("document", document).update();
            refs.insertRef(tenantId, source, null, new ExternalRefRepository.Ref(RefKind.DOCUMENT, "SYLLABUS-605", 1, document));
            refs.insertRef(tenantId, source, null, new ExternalRefRepository.Ref(RefKind.DOCUMENT, "SYLLABUS-605", 2, newer));
            refs.insertTombstone(tenantId, source, new ExternalRefRepository.Tombstone(RefKind.DOCUMENT, "SYLLABUS-605", newer), "export-withdrawing");
            return null;
        }));

        assertThat(carried.mapping().get("finding").asString()).as("control: nothing withdrawn").isEqualTo("EVIDENCE_FOUND");
        assertThat(withdrawn.mapping().get("finding").asString()).isEqualTo("AMBIGUOUS");
        assertThat(withdrawn.mapping().get("rationale").asString()).contains("Downgraded to ambiguous: Cites coun605.txt, withdrawn by export export-withdrawing.");
        assertThat(withdrawn.mapping().get("decision").isNull()).isTrue();
        assertThat(withdrawn.statements()).as("the same statements as the re-run that carries").isLessThanOrEqualTo(carried.statements());
    }

    @Test
    void aFindingWhoseCourseWasWithdrawnIsNotCarriedAsFoundAndSaysWhichCourse() {
        Rerun carried = rerun((tenant, document) -> { });
        Rerun withdrawn = rerun((tenant, document) -> withdraw(tenant, RefKind.COURSE, courseOf(tenant, document)));

        assertThat(withdrawn.mapping().get("finding").asString()).isEqualTo("AMBIGUOUS");
        assertThat(withdrawn.mapping().get("rationale").asString()).contains("Downgraded to ambiguous: Cites COUN 605, withdrawn by export export-withdrawing.");
        assertThat(withdrawn.mapping().get("decision").isNull()).isTrue();
        assertThat(withdrawn.statements()).isLessThanOrEqualTo(carried.statements());
    }

    private UUID courseOf(UUID tenantId, UUID document) {
        return TenantContext.runAs(tenantId, () -> jdbc.sql("SELECT cv.course_id FROM document d JOIN course_version cv ON cv.id = d.course_version_id WHERE d.id = :id")
                .param("id", document).query(UUID.class).single());
    }

    @Test
    void aStaleQuoteOfAWithdrawnCourseIsNotRecitedAgainstItsNewVersion() {
        UUID programId = fx.program(t, List.of("UT"));
        UUID cv605 = fx.course(t, programId, "COUN 605", true);
        UUID syllabus = fx.document(t, programId, "coun605.txt", "SYLLABUS", cv605, SYLLABUS_605);
        fx.approvedRuleVersion(t, "UT", "Demo rule set Utah course rerun", "Fictional.", fx.requirements("UT", List.of(
                AssessmentFixtures.subject("Ethics", "coursework in professional ethics and legal standards"))));
        fake.script("MATCH:UT-1", fx.matchOutput("EVIDENCE_FOUND", syllabus, 1, ETHICS_QUOTE, "Ethics content."));
        UUID assessmentId = fx.runAssessment(t, programId);
        UUID courseId = courseOf(t.tenantId(), syllabus);
        var added = mvc.post().uri("/api/v1/courses/" + courseId + "/versions").with(user(t.contributor())).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("catalogYear", "2027-28", "required", true))).exchange();
        assertThat(added).hasStatus(201);
        UUID newVersion = UUID.fromString(fx.read(added).get("versions").get(1).get("id").asString());
        UUID event = UUID.fromString(fx.read(mvc.get().uri("/api/v1/change-events").with(user(t.reviewer())).exchange()).get(0).get("id").asString());
        fx.document(t, programId, "coun605-2027.txt", "SYLLABUS", newVersion, SYLLABUS_605 + "\nFictional. Updated for 2027-28.");
        withdraw(t.tenantId(), RefKind.COURSE, courseId);

        assertThat(mvc.post().uri("/api/v1/change-events/" + event + "/rerun").with(user(t.reviewer())).with(csrf()).exchange()).hasStatus(202);
        runner.runPending();

        JsonNode after = fx.mappingFor(fx.mappings(t, assessmentId, "UT"), "UT-1");
        assertThat(after.get("finding").asString()).as("the quote is on the new page, and the course is withdrawn").isNotEqualTo("EVIDENCE_FOUND");
        assertThat(after.get("rationale").asString()).contains("Cites COUN 605, withdrawn by export export-withdrawing");
    }
}
