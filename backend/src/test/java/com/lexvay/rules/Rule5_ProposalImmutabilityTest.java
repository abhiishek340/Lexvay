package com.lexvay.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.lexvay.catalog.AbstractCatalogTest;
import com.lexvay.common.DatabaseAccess;
import com.lexvay.common.TenantContext;
import com.lexvay.document.DocumentKind;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Product rule 5 for catalog proposals (AC-3): a proposal, its decision and what the decision made are never changed or deleted. */
class Rule5_ProposalImmutabilityTest extends AbstractCatalogTest {

    UUID decided;
    UUID undecided;

    /** The schema owner: it holds every privilege, so only the trigger refuses an UPDATE or DELETE (the service's role cannot even try, SEC-5). */
    @Autowired
    void useOwner(DatabaseAccess access) {
        jdbc = access.owner();
    }

    @BeforeEach
    void setUp() {
        UUID programId = fx.program(t, List.of("CA"));
        UUID document = storeCatalog(programId, "program-page.html", DocumentKind.DEGREE_PLAN);
        var proposals = propose(programId, document);
        var accepted = proposalOf(proposals, "REQUIRED_COURSE", "code", "COUN 601");
        accept(accepted);
        decided = UUID.fromString(accepted.get("id").asString());
        undecided = UUID.fromString(proposalOf(proposals, "REQUIRED_COURSE", "code", "COUN 602").get("id").asString());
    }

    private void refuses(String sql) {
        assertThatThrownBy(() -> TenantContext.runAs(t.tenantId(), () -> jdbc.sql(sql).param("p", decided).update())).hasMessageContaining("immutable");
    }

    private void violates(String sql, String constraint) {
        assertThatThrownBy(() -> TenantContext.runAs(t.tenantId(), () -> jdbc.sql(sql).param("d", decided).param("u", undecided)
                .param("by", t.reviewer().id()).update())).hasMessageContaining(constraint);
    }

    @Test
    void aProposalCannotBeChangedOrDeleted() {
        refuses("UPDATE academic_proposal SET payload = '{}'::jsonb WHERE id = :p");
        refuses("UPDATE academic_proposal SET quote = 'Another quote' WHERE id = :p");
        refuses("DELETE FROM academic_proposal WHERE id = :p");
    }

    @Test
    void aDecisionCannotBeChangedOrDeleted() {
        refuses("UPDATE academic_proposal_decision SET decision = 'REJECTED', reason = 'Changed my mind' WHERE proposal_id = :p");
        refuses("DELETE FROM academic_proposal_decision WHERE proposal_id = :p");
    }

    @Test
    void whatADecisionMadeCannotBeChangedOrDeleted() {
        assertThat(count("SELECT count(*) FROM academic_proposal_entity WHERE proposal_id = ?", decided)).isEqualTo(1);
        refuses("UPDATE academic_proposal_entity SET outcome = 'MATCHED' WHERE proposal_id = :p");
        refuses("DELETE FROM academic_proposal_entity WHERE proposal_id = :p");
    }

    @Test
    void aProposalHasAtMostOneDecision() {
        violates("INSERT INTO academic_proposal_decision (proposal_id, tenant_id, decision, reason, decided_by) "
                + "SELECT proposal_id, tenant_id, 'REJECTED', 'Again', :by FROM academic_proposal_decision WHERE proposal_id = :d", "duplicate key");
    }

    @Test
    void aRejectionNeedsAReasonAndADecisionIsAcceptedOrRejected() {
        violates("INSERT INTO academic_proposal_decision (proposal_id, tenant_id, decision, decided_by) "
                + "SELECT :u, tenant_id, 'REJECTED', :by FROM academic_proposal_decision WHERE proposal_id = :d", "academic_proposal_rejection_has_reason");
        violates("INSERT INTO academic_proposal_decision (proposal_id, tenant_id, decision, reason, decided_by) "
                + "SELECT :u, tenant_id, 'DEFERRED', 'Later', :by FROM academic_proposal_decision WHERE proposal_id = :d", "violates check constraint");
    }

    private void insertsProposal(String kind, int charStart, int charEnd, String constraint) {
        violates("INSERT INTO academic_proposal (tenant_id, program_id, document_id, page_number, kind, payload, quote, char_start, char_end, parser_version) "
                + "SELECT tenant_id, program_id, document_id, page_number, '" + kind + "', payload, quote, " + charStart + ", " + charEnd
                + ", 'test-1' FROM academic_proposal WHERE id = :d", constraint);
    }

    @Test
    void aProposalNamesAKnownKindAndASpanThatEndsAfterItStarts() {
        insertsProposal("GUESS", 0, 5, "violates check constraint");
        insertsProposal("REQUIRED_COURSE", 5, 5, "academic_proposal_span");
        insertsProposal("REQUIRED_COURSE", -1, 5, "violates check constraint");
    }

    @Test
    void aReadingOfAPageIsStoredOnce() {
        violates("INSERT INTO academic_proposal (tenant_id, program_id, document_id, page_number, kind, payload, quote, char_start, char_end, parser_version) "
                + "SELECT tenant_id, program_id, document_id, page_number, kind, payload, quote, char_start, char_end, parser_version "
                + "FROM academic_proposal WHERE id = :d", "academic_proposal_unique_reading");
    }

    @Test
    void aProposalPointsAtAPageThatExists() {
        violates("INSERT INTO academic_proposal (tenant_id, program_id, document_id, page_number, kind, payload, quote, char_start, char_end, parser_version) "
                + "SELECT tenant_id, program_id, document_id, 99, kind, payload, quote, char_start, char_end, 'test-2' "
                + "FROM academic_proposal WHERE id = :d", "violates foreign key constraint");
    }
}
