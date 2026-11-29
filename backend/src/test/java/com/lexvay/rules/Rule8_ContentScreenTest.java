package com.lexvay.rules;

import static com.lexvay.common.TestCsrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

import com.lexvay.assessment.AbstractAssessmentTest;
import com.lexvay.assessment.AssessmentFixtures;
import com.lexvay.assessment.match.Passage;
import com.lexvay.assessment.match.PassageSearch;
import com.lexvay.common.TenantContext;
import com.lexvay.llm.LlmPurpose;
import com.lexvay.llm.LlmRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/**
 * Product rule 8 beyond the schema: a document that holds student data is quarantined before it can be searched, sent to a
 * model or packaged, and the screen reports rule codes, never the matched text (PRIV-1).
 */
class Rule8_ContentScreenTest extends AbstractAssessmentTest {

    /** Fixture, the rule that must hold it, and text of it that no output may carry. */
    record Planted(String file, String code, String secret) {
    }

    static final List<Planted> PLANTED = List.of(
            new Planted("ssn-advising-note.txt", "SSN_SHAPE", "219-09-9999"),
            new Planted("section-roster.txt", "ROSTER_HEADING", "Hannah Kim"),
            new Planted("intake-dob.txt", "DATE_OF_BIRTH", "04/12/2001"),
            new Planted("ta-list.txt", "MANY_PERSON_NAMES", "Priya Nair"),
            new Planted("hour-log-completed.txt", "SIGNED_EVALUATION_BLOCK", "Samuel Okafor"));

    @Autowired PassageSearch search;
    @Autowired JdbcClient jdbc;

    UUID programId;
    UUID clean;
    Map<String, UUID> planted = new java.util.LinkedHashMap<>();

    @BeforeEach
    void uploadFixtures() throws IOException {
        programId = fx.program(t, List.of("CA"));
        var settings = mvc.put().uri("/api/v1/privacy/settings").with(user(t.admin())).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("studentIdMasks", List.of("U#######"), "staffEmailDomains", List.of("example.edu"))))
                .exchange();
        assertThat(settings).hasStatus(200);
        clean = fx.document(t, programId, "clean-syllabus.txt", "SYLLABUS", null, fixture("clean-syllabus.txt"));
        for (Planted p : PLANTED) {
            planted.put(p.file(), fx.document(t, programId, p.file(), "HANDBOOK", null, fixture(p.file())));
        }
    }

    private static String fixture(String file) throws IOException {
        return Files.readString(Path.of("src", "test", "resources", "privacy", file), StandardCharsets.UTF_8);
    }

    private JsonNode document(UUID id) {
        return fx.read(mvc.get().uri("/api/v1/documents/" + id).with(user(t.contributor())).exchange());
    }

    private List<UUID> foundByRequirementSearch() {
        return TenantContext.runAs(t.tenantId(), () -> search.search(programId, "Ethics",
                "coursework in professional ethics and legal standards", List.of("practicum", "hours", "ethics"), 50)
                .stream().map(Passage::documentId).distinct().toList());
    }

    @Test
    void aClassOfStudentDataIsHeldWithRuleCodesAndACleanSyllabusPasses() {
        for (Planted p : PLANTED) {
            JsonNode privacy = document(planted.get(p.file())).get("privacy");
            assertThat(privacy.get("kind").asString()).as(p.file()).isEqualTo("SCREEN_FLAGGED");
            assertThat(privacy.get("reasons").toString()).as(p.file()).contains(p.code()).doesNotContain(p.secret());
        }
        assertThat(document(clean).get("privacy").isNull()).isTrue();
    }

    @Test
    void aHeldDocumentIsNotSearchableAndACleanOneIs() throws Exception {
        assertThat(foundByRequirementSearch()).contains(clean).doesNotContainAnyElementsOf(planted.values());
        var hits = mvc.get().uri("/api/v1/programs/" + programId + "/search?q=ethics").with(user(t.reviewer())).exchange();
        assertThat(hits).hasStatus(200);
        assertThat(hits.getResponse().getContentAsString()).contains(clean.toString());
        for (UUID held : planted.values()) {
            assertThat(hits.getResponse().getContentAsString()).doesNotContain(held.toString());
        }
    }

    @Test
    void theirTextNeverReachesTheModel() {
        fx.approvedRuleVersion(t, "CA", "Demo rule set California privacy", "Fictional CA rule.", fx.requirements("CA", List.of(
                AssessmentFixtures.withTerms(AssessmentFixtures.subject("Ethics", "coursework in professional ethics and legal standards"),
                        "practicum", "hours"))));
        fx.fakeScript("MATCH:CA-1", fx.matchOutput("EVIDENCE_MISSING", null, null, null, "Nothing quoted."));
        fx.runAssessment(t, programId);

        List<LlmRequest> matching = fake.calls().stream().filter(c -> c.purpose() == LlmPurpose.MATCH_EVIDENCE).toList();
        assertThat(matching).isNotEmpty();
        String shown = matching.stream().map(c -> c.systemPrompt() + c.userPrompt()).reduce("", String::concat);
        assertThat(shown).contains("professional ethics");
        for (Planted p : PLANTED) {
            assertThat(shown).as(p.file()).doesNotContain(p.secret());
        }
        for (String name : List.of("Daniel Reyes", "Hannah Kim", "Taylor Brooks", "Ethan Brooks", "Maria Lopez")) {
            assertThat(shown).doesNotContain(name);
        }
    }

    @Test
    void anAdministratorConfirmsADocumentCleanAndItBecomesSearchable() {
        UUID taList = planted.get("ta-list.txt");
        MvcTestResult confirmed = mvc.post().uri("/api/v1/documents/" + taList + "/privacy/confirm-clean").with(user(t.admin())).with(csrf()).exchange();
        assertThat(confirmed).hasStatus(200);
        assertThat(document(taList).get("privacy").get("kind").asString()).isEqualTo("CONFIRMED_CLEAN");
        assertThat(foundByRequirementSearch()).contains(taList);
    }

    @Test
    void aWithdrawnDocumentStaysOut() {
        UUID roster = planted.get("section-roster.txt");
        assertThat(mvc.post().uri("/api/v1/documents/" + roster + "/privacy/withdraw").with(user(t.admin())).with(csrf()).exchange()).hasStatus(200);
        assertThat(document(roster).get("privacy").get("kind").asString()).isEqualTo("WITHDRAWN");
        assertThat(foundByRequirementSearch()).doesNotContain(roster);
        assertThat(mvc.post().uri("/api/v1/documents/" + roster + "/privacy/confirm-clean").with(user(t.admin())).with(csrf()).exchange())
                .as("a decision is final").hasStatus(409);
    }

    @Test
    void onlyAnAdministratorDecidesAndOnlyAnAdministratorReadsAHeldDocument() {
        UUID roster = planted.get("section-roster.txt");
        assertThat(mvc.post().uri("/api/v1/documents/" + roster + "/privacy/confirm-clean").with(user(t.signer())).with(csrf()).exchange()).hasStatus(403);
        assertThat(mvc.post().uri("/api/v1/documents/" + roster + "/privacy/withdraw").with(user(t.contributor())).with(csrf()).exchange()).hasStatus(403);
        assertThat(mvc.get().uri("/api/v1/documents/" + roster + "/pages/1").with(user(t.contributor())).exchange()).hasStatus(404);
        assertThat(mvc.get().uri("/api/v1/documents/" + roster + "/file").with(user(t.contributor())).exchange()).hasStatus(404);
        assertThat(mvc.get().uri("/api/v1/documents/" + roster + "/pages/1").with(user(t.admin())).exchange()).hasStatus(200);
        assertThat(mvc.get().uri("/api/v1/documents/" + clean + "/pages/1").with(user(t.contributor())).exchange()).hasStatus(200);
    }

    @Test
    void aHeldDocumentCannotBeCitedAsEvidence() {
        UUID plan = planted.get("ssn-advising-note.txt");
        assertThat(fx.fact(t, programId, "TOTAL_CREDITS", "60", plan, 1, "coursework in professional ethics and legal standards"))
                .hasStatus(400);
    }

    @Test
    void theAuditNamesTheRulesAndNeverTheText() throws Exception {
        String detail = TenantContext.runAs(t.tenantId(), () -> jdbc.sql(
                "SELECT string_agg(detail::text, ' ') FROM audit_log WHERE action LIKE 'DOCUMENT_PRIVACY%'").query(String.class).single());
        assertThat(detail).contains("SSN_SHAPE", "ROSTER_HEADING");
        for (Planted p : PLANTED) {
            assertThat(detail).doesNotContain(p.secret());
        }
        long flagged = TenantContext.runAs(t.tenantId(), () -> jdbc.sql(
                "SELECT count(*) FROM audit_log WHERE action = 'DOCUMENT_PRIVACY_FLAGGED' AND user_id IS NULL").query(Long.class).single());
        assertThat(flagged).isEqualTo(PLANTED.size());
    }

    @Test
    void aNoteWithStudentDataIsRefusedWithTheRuleAndNotTheText() throws Exception {
        var scenario = new com.lexvay.review.ReviewFixtures(mvc, json, fx).californiaScenario(t, "notes");
        var refused = new com.lexvay.review.ReviewFixtures(mvc, json, fx).review(t.reviewer(), scenario.foundMapping(), "ACCEPTED",
                "Ask Maria, her number is 123-45-6789");
        assertThat(refused).hasStatus(400);
        String body = refused.getResponse().getContentAsString();
        assertThat(body).contains("SSN_SHAPE").doesNotContain("123-45-6789").doesNotContain("Maria");
        assertThat(new com.lexvay.review.ReviewFixtures(mvc, json, fx).review(t.reviewer(), scenario.foundMapping(), "ACCEPTED", "Covers ethics directly.")).hasStatus(201);
    }

    @Test
    void anUploadNeedsTheAttestationAndStoresIt() throws Exception {
        var file = new MockMultipartFile("file", "plain.txt", "text/plain", "Professional ethics syllabus. Fictional.".getBytes(StandardCharsets.UTF_8));
        var without = mvc.perform(multipart("/api/v1/programs/" + programId + "/documents").file(file).param("kind", "HANDBOOK")
                .with(user(t.contributor())).with(csrf()));
        assertThat(without).hasStatus(400);
        var refused = mvc.perform(multipart("/api/v1/programs/" + programId + "/documents").file(file).param("kind", "HANDBOOK").param("attested", "false")
                .with(user(t.contributor())).with(csrf()));
        assertThat(refused).hasStatus(400);
        assertThat(refused.getResponse().getContentAsString()).contains("curriculum document");
        long attested = TenantContext.runAs(t.tenantId(), () -> jdbc.sql("SELECT count(*) FROM document_attestation WHERE created_by = :u")
                .param("u", t.contributor().id()).query(Long.class).single());
        assertThat(attested).as("one per accepted upload").isEqualTo(PLANTED.size() + 1);
    }
}
