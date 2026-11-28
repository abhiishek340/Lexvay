package com.lexvay.catalog;

import static com.lexvay.common.TestCsrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.lexvay.assessment.AbstractAssessmentTest;
import com.lexvay.audit.AuditEntry;
import com.lexvay.audit.AuditRepository;
import com.lexvay.auth.LexvayUser;
import com.lexvay.common.TenantContext;
import com.lexvay.document.DocumentKind;
import com.lexvay.document.DocumentService;
import com.lexvay.document.FileType;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** A tenant with a program, and the calls of the catalog API with the jobs run in between. */
public abstract class AbstractCatalogTest extends AbstractAssessmentTest {

    @Autowired protected DocumentService documentService;
    @Autowired protected TransactionTemplate transaction;
    @Autowired protected JdbcClient jdbc;
    @Autowired protected AuditRepository audit;

    /** Stores a fixture the way an academic export does, so that HTML is accepted, and runs its ingest job; the document id. */
    protected UUID storeCatalog(UUID programId, String fixture, DocumentKind kind) {
        UUID documentId = TenantContext.runAs(t.tenantId(), () -> transaction.execute(status ->
                documentService.store(programId, fixture, CatalogFixtures.bytes(fixture), kind, null, FileType.fromFilename(fixture)))).documentId();
        runner.runPending();
        return documentId;
    }

    protected MvcTestResult requestProposals(LexvayUser as, UUID programId, UUID documentId) {
        return mvc.post().uri("/api/v1/programs/" + programId + "/catalog-documents/" + documentId + "/propose").with(user(as)).with(csrf()).exchange();
    }

    /** Asks as a reviewer, runs the job and returns the program's proposals. */
    protected JsonNode propose(UUID programId, UUID documentId) {
        assertThat(requestProposals(t.reviewer(), programId, documentId)).hasStatus(202);
        runner.runPending();
        return proposals(programId);
    }

    protected JsonNode proposals(UUID programId) {
        var result = mvc.get().uri("/api/v1/programs/" + programId + "/proposals").with(user(t.signer())).exchange();
        assertThat(result).hasStatus(200);
        return fx.read(result);
    }

    /** The one proposal of the kind whose payload has {@code key} equal to {@code value}; the first one when {@code key} is null. */
    protected static JsonNode proposalOf(JsonNode proposals, String kind, String key, String value) {
        for (JsonNode proposal : proposals) {
            if (proposal.get("kind").asString().equals(kind)
                    && (key == null || value.equals(proposal.get("payload").get(key).asString()))) {
                return proposal;
            }
        }
        throw new AssertionError("No " + kind + " proposal with " + key + " " + value + " in " + proposals);
    }

    protected MvcTestResult decide(LexvayUser as, JsonNode proposal, String decision, String reason) {
        Map<String, Object> body = new HashMap<>(Map.of("decision", decision));
        if (reason != null) {
            body.put("reason", reason);
        }
        return decide(as, proposal.get("id").asString(), body);
    }

    protected MvcTestResult decide(LexvayUser as, String proposalId, Map<String, Object> body) {
        return mvc.post().uri("/api/v1/proposals/" + proposalId + "/decision").with(user(as)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)).exchange();
    }

    /** Accepts as a reviewer and returns the decided proposal. */
    protected JsonNode accept(JsonNode proposal) {
        var result = decide(t.reviewer(), proposal, "ACCEPTED", null);
        assertThat(result).hasStatus(200);
        return fx.read(result);
    }

    protected List<AuditEntry> auditOf(UUID entityId) {
        return TenantContext.runAs(t.tenantId(), () -> audit.forEntity(entityId));
    }

    protected long count(String sql, Object... params) {
        return TenantContext.runAs(t.tenantId(), () -> {
            var statement = jdbc.sql(sql);
            for (int i = 0; i < params.length; i++) {
                statement = statement.param(params[i]);
            }
            return statement.query(Long.class).single();
        });
    }
}
