package com.lexvay.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.lexvay.assessment.AssessmentFixtures;
import com.lexvay.document.DocumentKind;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * The missing-evidence manifest on a fictional program (AC-3): what it lists before anything is accepted, how the list shrinks as
 * documents are stored and facts accepted, which requirements each entry blocks, and that it states no verdict.
 */
class EvidenceManifestApiTest extends AbstractCatalogTest {

    UUID programId;

    @BeforeEach
    void setUp() {
        programId = fx.program(t, List.of("CA", "UT"));
        fx.course(t, programId, "COUN 601", true, "3");
        fx.course(t, programId, "COUN 602", true);
        fx.course(t, programId, "COUN 650", false, "3");
        fx.approvedRuleVersion(t, "CA", "Demo rule set CA manifest", "Fictional.", fx.requirements("CA", List.of(
                AssessmentFixtures.numeric("NUMERIC", "TOTAL_CREDITS", ">=", 48, "At least 48 semester credits."),
                AssessmentFixtures.numeric("SUPERVISED_HOURS", "PRACTICUM_HOURS", ">=", 100, "At least 100 hours of practicum."),
                AssessmentFixtures.numeric("SUPERVISED_HOURS", "INTERNSHIP_HOURS", ">=", 600, "At least 600 hours of internship."),
                AssessmentFixtures.subject("Ethics", "Coursework in professional ethics."),
                AssessmentFixtures.specific("Jurisdiction course", "A course on the state's own practice law."))));
    }

    private JsonNode manifest() {
        var result = mvc.get().uri("/api/v1/programs/" + programId + "/evidence-manifest").with(user(t.signer())).exchange();
        assertThat(result).hasStatus(200);
        return fx.read(result);
    }

    private static JsonNode entry(JsonNode manifest, String kind, String subject) {
        for (JsonNode entry : manifest.get("entries")) {
            if (entry.get("kind").asString().equals(kind) && (subject == null ? entry.get("subject").isNull() : subject.equals(entry.get("subject").asString()))) {
                return entry;
            }
        }
        return null;
    }

    private static List<String> refs(JsonNode entry) {
        return entry.get("requirements").valueStream().map(r -> r.get("ref").asString()).toList();
    }

    @Test
    void beforeAnythingIsStoredEveryGapIsListedWithTheRequirementsItBlocks() {
        JsonNode manifest = manifest();

        assertThat(manifest.get("catalogYear").asString()).isEqualTo("2026-27");
        assertThat(manifest.get("rules")).extracting(r -> r.get("jurisdiction").asString()).containsExactly("CA");
        assertThat(manifest.get("jurisdictionsWithoutRule")).extracting(JsonNode::asString).containsExactly("UT");
        assertThat(refs(entry(manifest, "CATALOG_YEAR", null))).containsExactly("CA-1", "CA-2", "CA-3", "CA-4", "CA-5");
        assertThat(entry(manifest, "CATALOG_YEAR", null).get("reason").asString()).contains("2026-27");
        assertThat(refs(entry(manifest, "PROGRAM_TOTAL_CREDITS", null))).containsExactly("CA-1");
        assertThat(refs(entry(manifest, "PRACTICUM_HOURS", null))).containsExactly("CA-2");
        assertThat(refs(entry(manifest, "INTERNSHIP_HOURS", null))).containsExactly("CA-3");
        assertThat(refs(entry(manifest, "SUPERVISION_POLICY", null))).containsExactly("CA-2", "CA-3");
        assertThat(refs(entry(manifest, "COURSE_DESCRIPTION", "COUN 601"))).containsExactly("CA-4");
        assertThat(refs(entry(manifest, "COURSE_DESCRIPTION", "COUN 602"))).containsExactly("CA-4");
        assertThat(entry(manifest, "COURSE_DESCRIPTION", "COUN 650")).as("an elective is not required").isNull();
        assertThat(refs(entry(manifest, "COURSE_CREDITS", "COUN 602"))).containsExactly("CA-1");
        assertThat(entry(manifest, "COURSE_CREDITS", "COUN 601")).isNull();
        assertThat(refs(entry(manifest, "GROUP_MINIMUM", "Electives"))).containsExactly("CA-1");
        assertThat(manifest.get("entries").get(0).get("requirements").get(0).get("jurisdiction").asString()).isEqualTo("CA");
    }

    @Test
    void storingAndAcceptingShrinksTheListAndNothingElseChangesIt() {
        UUID plan = storeCatalog(programId, "program-page.html", DocumentKind.DEGREE_PLAN);
        JsonNode proposals = propose(programId, plan);

        JsonNode stored = manifest();
        assertThat(entry(stored, "CATALOG_YEAR", null)).as("the page names 2026-27").isNull();
        assertThat(entry(stored, "PROGRAM_TOTAL_CREDITS", null)).as("proposed is not accepted").isNotNull();
        assertThat(entry(stored, "PRACTICUM_HOURS", null)).isNotNull();

        accept(proposalOf(proposals, "PROGRAM_TOTAL_CREDITS", null, null));
        accept(proposalOf(proposals, "PRACTICUM_HOURS", null, null));
        accept(proposalOf(proposals, "INTERNSHIP_HOURS", null, null));
        JsonNode accepted = manifest();
        assertThat(entry(accepted, "PROGRAM_TOTAL_CREDITS", null)).isNull();
        assertThat(entry(accepted, "PRACTICUM_HOURS", null)).isNull();
        assertThat(entry(accepted, "INTERNSHIP_HOURS", null)).isNull();
        assertThat(entry(accepted, "SUPERVISION_POLICY", null)).as("a degree plan is not a handbook").isNotNull();
        assertThat(accepted.get("entries")).hasSize(stored.get("entries").size() - 3);

        fx.document(t, programId, "handbook.txt", "HANDBOOK", null, "Fictional. Prototype data. Handbook. Clinical supervision is arranged by the field office.");
        assertThat(entry(manifest(), "SUPERVISION_POLICY", null)).isNull();
    }

    @Test
    void anAcceptedDescriptionOrASyllabusSuppliesTheCourseDescription() {
        UUID pages = storeCatalog(programId, "course-pages.html", DocumentKind.HANDBOOK);
        JsonNode proposals = propose(programId, pages);
        assertThat(entry(manifest(), "COURSE_DESCRIPTION", "COUN 601")).isNotNull();

        accept(proposalOf(proposals, "COURSE_DESCRIPTION", "code", "COUN 601"));

        JsonNode manifest = manifest();
        assertThat(entry(manifest, "COURSE_DESCRIPTION", "COUN 601")).isNull();
        assertThat(entry(manifest, "COURSE_DESCRIPTION", "COUN 602")).isNotNull();

        UUID version602 = fx.courseVersionOf(t, programId, "COUN 602");
        fx.document(t, programId, "coun602.txt", "SYLLABUS", version602, SYLLABUS_605);
        assertThat(entry(manifest(), "COURSE_DESCRIPTION", "COUN 602")).isNull();
    }

    @Test
    void aProgramWithoutAnApprovedRuleInForceHasNoEntries() {
        UUID bare = fx.program(t, List.of("UT"));
        fx.course(t, bare, "COUN 601", true, "3");

        var result = mvc.get().uri("/api/v1/programs/" + bare + "/evidence-manifest").with(user(t.reviewer())).exchange();

        assertThat(result).hasStatus(200);
        assertThat(fx.read(result).get("entries")).isEmpty();
        assertThat(fx.read(result).get("jurisdictionsWithoutRule")).extracting(JsonNode::asString).containsExactly("UT");
    }

    @Test
    void theManifestIsComputedOnEveryReadAndStatesNoVerdict() {
        long before = count("SELECT count(*) FROM audit_log");

        String text = manifest().toString().toLowerCase(Locale.ROOT);

        assertThat(manifest().toString()).isEqualTo(manifest().toString());
        assertThat(count("SELECT count(*) FROM audit_log")).as("a read writes nothing").isEqualTo(before);
        assertThat(text).doesNotContain("compliant", "meets requirements", "does not meet", "determin", "satisf", "violat", "fail");
    }

    @Test
    void anUnknownProgramIsNotFound() {
        assertThat(mvc.get().uri("/api/v1/programs/" + UUID.randomUUID() + "/evidence-manifest").with(user(t.reviewer())).exchange()).hasStatus(404);
    }
}
