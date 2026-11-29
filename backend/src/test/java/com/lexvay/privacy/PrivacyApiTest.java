package com.lexvay.privacy;

import static com.lexvay.common.TestCsrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.lexvay.assessment.AbstractAssessmentTest;
import com.lexvay.audit.AuditEntry;
import com.lexvay.audit.AuditRepository;
import com.lexvay.common.TenantContext;
import com.lexvay.evidencepackage.PackageSourceRepository;
import com.lexvay.review.ReviewFixtures;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/** The administrator's side of the privacy screen: settings, decisions and what the audit records (PRIV-1). */
class PrivacyApiTest extends AbstractAssessmentTest {

    @Autowired AuditRepository audit;
    @Autowired PackageSourceRepository packageSource;
    @Autowired PrivacyRepository privacy;
    @Autowired JdbcClient jdbc;

    UUID programId;

    @BeforeEach
    void createProgram() {
        programId = fx.program(t, List.of("CA"));
    }

    private MvcTestResult putSettings(List<String> masks, List<String> domains) {
        return mvc.put().uri("/api/v1/privacy/settings").with(user(t.admin())).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("studentIdMasks", masks, "staffEmailDomains", domains))).exchange();
    }

    private JsonNode privacyOf(UUID documentId) {
        return fx.read(mvc.get().uri("/api/v1/documents/" + documentId).with(user(t.admin())).exchange()).get("privacy");
    }

    private List<AuditEntry> audited(UUID entityId) {
        return TenantContext.runAs(t.tenantId(), () -> audit.forEntity(entityId));
    }

    @Test
    void anAdministratorChangesTheSettingsAndTheAuditNamesBeforeAndAfter() {
        assertThat(putSettings(List.of("U#######"), List.of("example.edu"))).hasStatus(200);
        assertThat(putSettings(List.of(), List.of("example.edu", "mail.example.edu"))).hasStatus(200);

        var read = mvc.get().uri("/api/v1/privacy/settings").with(user(t.admin())).exchange();
        assertThat(read).hasStatus(200);
        JsonNode settings = fx.read(read);
        assertThat(settings.get("studentIdMasks")).isEmpty();
        assertThat(settings.get("staffEmailDomains").toString()).contains("mail.example.edu");

        List<AuditEntry> entries = audited(t.tenantId()).stream().filter(e -> e.action().equals("PRIVACY_SETTINGS_CHANGED")).toList();
        assertThat(entries).hasSize(2);
        assertThat(entries.get(0).userId()).isEqualTo(t.admin().id());
        assertThat(entries.toString()).contains("U#######");
    }

    @Test
    void onlyAnAdministratorReadsOrChangesTheSettings() {
        assertThat(mvc.get().uri("/api/v1/privacy/settings").with(user(t.contributor())).exchange()).hasStatus(403);
        assertThat(mvc.put().uri("/api/v1/privacy/settings").with(user(t.reviewer())).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"studentIdMasks\":[],\"staffEmailDomains\":[]}").exchange()).hasStatus(403);
    }

    @Test
    void theTenantsStudentIdMaskIsWhatHoldsAnIdentifier() {
        UUID before = fx.document(t, programId, "visit-1.txt", "HANDBOOK", null, "Fictional. Trainee U1234567 visited the site.");
        assertThat(privacyOf(before).isNull()).as("no mask is set yet").isTrue();
        assertThat(putSettings(List.of("U#######"), List.of("example.edu"))).hasStatus(200);
        UUID after = fx.document(t, programId, "visit-2.txt", "HANDBOOK", null, "Fictional. Trainee U7654321 visited the site.");
        assertThat(privacyOf(after).get("reasons").toString()).contains("STUDENT_ID_PATTERN").doesNotContain("U7654321");
    }

    @Test
    void withoutStaffDomainsEveryAddressHoldsTheDocumentAndAStaffDomainReleasesIt() {
        UUID held = fx.document(t, programId, "contact-1.txt", "HANDBOOK", null, "Fictional. Write to the advisor at advising@example.edu.");
        assertThat(privacyOf(held).get("reasons").toString()).contains("NON_STAFF_EMAIL").doesNotContain("advising@example.edu");
        assertThat(putSettings(List.of(), List.of("example.edu"))).hasStatus(200);
        UUID passed = fx.document(t, programId, "contact-2.txt", "HANDBOOK", null, "Fictional. Write to the advisor at advising@example.edu today.");
        assertThat(privacyOf(passed).isNull()).isTrue();
    }

    @Test
    void anAdministratorsDecisionIsAuditedWithTheRulesAndTheirNameAndStandsAfterAReRead() {
        UUID document = fx.document(t, programId, "grades.txt", "HANDBOOK", null,
                "Fictional. Course roster for the fall term.\nStudent   Grade\n");
        assertThat(mvc.post().uri("/api/v1/documents/" + document + "/privacy/confirm-clean").with(user(t.admin())).with(csrf()).exchange())
                .hasStatus(200);

        List<AuditEntry> entries = audited(document).stream().filter(e -> e.action().startsWith("DOCUMENT_PRIVACY")).toList();
        assertThat(entries).extracting(AuditEntry::action).containsExactlyInAnyOrder("DOCUMENT_PRIVACY_FLAGGED", "DOCUMENT_PRIVACY_CONFIRMED_CLEAN");
        AuditEntry decision = entries.stream().filter(e -> e.action().equals("DOCUMENT_PRIVACY_CONFIRMED_CLEAN")).findFirst().orElseThrow();
        assertThat(decision.userId()).isEqualTo(t.admin().id());
        assertThat(decision.detail().toString()).contains("ROSTER_HEADING");
        assertThat(privacyOf(document).get("kind").asString()).isEqualTo("CONFIRMED_CLEAN");
        assertThat(privacyOf(document).get("reasons").toString()).as("the rules that held it stay on record").contains("ROSTER_HEADING");
    }

    @Test
    void aDocumentTheScreenDoesNotHoldCannotBeDecided() {
        UUID document = fx.document(t, programId, "syllabus.txt", "SYLLABUS", null, AbstractAssessmentTest.SYLLABUS_605);
        assertThat(mvc.post().uri("/api/v1/documents/" + document + "/privacy/withdraw").with(user(t.admin())).with(csrf()).exchange())
                .hasStatus(409);
    }

    /** An evidence package carries the quotes of the documents it cites; a document the screen holds is not one of them. */
    @Test
    void aHeldDocumentIsLeftOutOfAnEvidencePackage() {
        var scenario = new ReviewFixtures(mvc, json, fx).californiaScenario(t, "package");
        UUID ca = jdbc.sql("SELECT id FROM jurisdiction WHERE code = 'CA'").query(UUID.class).single();
        UUID syllabus = TenantContext.runAs(t.tenantId(), () -> jdbc.sql("SELECT id FROM document WHERE filename = 'coun605.txt'")
                .query(UUID.class).single());
        assertThat(TenantContext.runAs(t.tenantId(), () -> packageSource.quotes(scenario.assessmentId(), ca)))
                .extracting(PackageSourceRepository.Quote::documentId).contains(syllabus).hasSize(2);

        TenantContext.runAs(t.tenantId(), () -> {
            privacy.insertEvent(t.tenantId(), syllabus, PrivacyEventKind.SCREEN_FLAGGED, List.of("ROSTER_HEADING"), null);
            return null;
        });

        assertThat(TenantContext.runAs(t.tenantId(), () -> packageSource.quotes(scenario.assessmentId(), ca)))
                .as("the degree plan's quote stays, the held syllabus's is gone")
                .extracting(PackageSourceRepository.Quote::filename).containsExactly("degree-plan.txt");
    }
}
