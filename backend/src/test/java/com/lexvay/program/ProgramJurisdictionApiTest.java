package com.lexvay.program;

import static com.lexvay.common.TestCsrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.lexvay.audit.AuditRepository;
import com.lexvay.auth.LexvayUser;
import com.lexvay.common.AbstractDatabaseTest;
import com.lexvay.common.TenantContext;
import com.lexvay.common.TestTenants;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Adding a target state to a program (AC-2b, D-654): administrators only, add-only, audited, for any program. */
class ProgramJurisdictionApiTest extends AbstractDatabaseTest {

    @Autowired MockMvcTester mvc;
    @Autowired TestTenants tenants;
    @Autowired ObjectMapper json;
    @Autowired AuditRepository audit;

    TestTenants.TenantWithUsers t;
    UUID programId;

    @BeforeEach
    void setUp() {
        t = tenants.create("states");
        var created = mvc.post().uri("/api/v1/programs").with(user(t.contributor())).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("name", "P", "licenseType", "L", "catalogYear", "2026-27", "jurisdictions", List.of("CA"))))
                .exchange();
        programId = UUID.fromString(read(created).get("id").asString());
    }

    private JsonNode read(MvcTestResult result) {
        return json.readTree(result.getResponse().getContentAsByteArray());
    }

    private MvcTestResult add(LexvayUser actor, UUID program, String body) {
        return mvc.post().uri("/api/v1/programs/" + program + "/jurisdictions").with(user(actor)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(body).exchange();
    }

    @Test
    void anAdministratorAddsATargetStateAndItIsAudited() {
        var result = add(t.admin(), programId, "{\"jurisdiction\":\"UT\"}");

        assertThat(result).hasStatus(201);
        assertThat(read(result).get("jurisdictions")).extracting(JsonNode::asString).containsExactly("CA", "UT");
        var entry = TenantContext.runAs(t.tenantId(), () -> audit.forEntity(programId)).stream()
                .filter(e -> e.action().equals("PROGRAM_JURISDICTION_ADDED")).findFirst().orElseThrow();
        assertThat(entry.userId()).isEqualTo(t.admin().id());
        assertThat(entry.detail()).containsEntry("jurisdiction", "UT");
        assertThat(read(mvc.get().uri("/api/v1/programs/" + programId).with(user(t.reviewer())).exchange()).get("jurisdictions")).hasSize(2);
    }

    @Test
    void aStateThatIsAlreadyATargetIsAConflictAndNothingIsAudited() {
        var again = add(t.admin(), programId, "{\"jurisdiction\":\"CA\"}");

        assertThat(again).hasStatus(409);
        assertThat(TenantContext.runAs(t.tenantId(), () -> audit.forEntity(programId)).stream()
                .anyMatch(e -> e.action().equals("PROGRAM_JURISDICTION_ADDED"))).isFalse();
    }

    @Test
    void anUnknownCodeIsNotFoundAndAMalformedOneIsABadRequest() {
        assertThat(add(t.admin(), programId, "{\"jurisdiction\":\"ZZ\"}")).hasStatus(404);
        assertThat(add(t.admin(), programId, "{\"jurisdiction\":\"utah\"}")).hasStatus(400);
        assertThat(add(t.admin(), programId, "{}")).hasStatus(400);
        assertThat(add(t.admin(), UUID.randomUUID(), "{\"jurisdiction\":\"UT\"}")).hasStatus(404);
    }

    @Test
    void onlyAnAdministratorMayAddOneAndAnotherTenantCannotSeeTheProgram() {
        for (LexvayUser other : List.of(t.contributor(), t.reviewer(), t.signer())) {
            assertThat(add(other, programId, "{\"jurisdiction\":\"UT\"}")).hasStatus(403);
        }
        var elsewhere = tenants.create("states-other");
        assertThat(add(elsewhere.admin(), programId, "{\"jurisdiction\":\"UT\"}")).hasStatus(404);
        assertThat(read(mvc.get().uri("/api/v1/programs/" + programId).with(user(t.admin())).exchange()).get("jurisdictions")).hasSize(1);
    }
}
