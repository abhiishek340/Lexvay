package com.lexvay.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.lexvay.catalog.AbstractCatalogTest;
import com.lexvay.common.TenantContext;
import com.lexvay.document.DocumentKind;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

/** Product rule 7 for catalog proposals (AC-3): another tenant, or no tenant, sees and writes nothing, and the policies fail closed. */
class Rule7_ProposalIsolationTest extends AbstractCatalogTest {

    static final List<String> TABLES = List.of("academic_proposal", "academic_proposal_decision", "academic_proposal_entity");

    UUID proposalId;
    UUID undecidedId;
    UUID otherTenantId;

    @BeforeEach
    void setUp() {
        UUID programId = fx.program(t, List.of("CA"));
        UUID document = storeCatalog(programId, "program-page.html", DocumentKind.DEGREE_PLAN);
        var proposals = propose(programId, document);
        var accepted = proposalOf(proposals, "REQUIRED_COURSE", "code", "COUN 601");
        accept(accepted);
        proposalId = UUID.fromString(accepted.get("id").asString());
        undecidedId = UUID.fromString(proposalOf(proposals, "REQUIRED_COURSE", "code", "COUN 602").get("id").asString());
        otherTenantId = tenants.create("proposal-isolation").tenantId();
    }

    private long rows(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }

    @Test
    void theOwnerTenantSeesItsRows() {
        TenantContext.runAs(t.tenantId(), () -> {
            assertThat(rows("academic_proposal")).isEqualTo(8);
            assertThat(rows("academic_proposal_decision")).isEqualTo(1);
            assertThat(rows("academic_proposal_entity")).isEqualTo(1);
            return null;
        });
    }

    @Test
    void anotherTenantSeesNoRow() {
        TenantContext.runAs(otherTenantId, () -> {
            TABLES.forEach(table -> assertThat(rows(table)).as(table).isZero());
            return null;
        });
    }

    @Test
    void noTenantSeesNoRowAndWritesNone() {
        TenantContext.runWithoutTenant(() -> {
            TABLES.forEach(table -> assertThat(rows(table)).as(table).isZero());
            assertThatThrownBy(() -> jdbc.sql("INSERT INTO academic_proposal_decision (proposal_id, tenant_id, decision, reason, decided_by) "
                    + "VALUES (:p, :t, 'REJECTED', 'x', :u)").param("p", undecidedId).param("t", t.tenantId()).param("u", t.reviewer().id()).update())
                    .isInstanceOf(DataAccessException.class);
            return null;
        });
    }

    @Test
    void aTenantCannotWriteRowsForAnotherTenantOrDecideItsProposal() {
        TenantContext.runAs(otherTenantId, () -> {
            assertThatThrownBy(() -> jdbc.sql("INSERT INTO academic_proposal_decision (proposal_id, tenant_id, decision, reason, decided_by) "
                    + "VALUES (:p, :t, 'REJECTED', 'x', :u)").param("p", undecidedId).param("t", t.tenantId()).param("u", t.reviewer().id()).update())
                    .isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> jdbc.sql("INSERT INTO academic_proposal_entity (proposal_id, tenant_id, entity_kind, entity_id, outcome) "
                    + "VALUES (:p, :t, 'COURSE', :c, 'CREATED')").param("p", proposalId).param("t", t.tenantId()).param("c", UUID.randomUUID()).update())
                    .isInstanceOf(DataAccessException.class);
            return null;
        });
        var otherReviewer = tenants.create("other-decider").reviewer();
        assertThat(decide(otherReviewer, undecidedId.toString(), Map.of("decision", "REJECTED", "reason", "Not mine"))).hasStatus(404);
    }

    @Test
    void everyProposalTableForcesRowLevelSecurityWithAPolicy() {
        for (String table : TABLES) {
            var row = jdbc.sql("SELECT c.relrowsecurity AS enabled, c.relforcerowsecurity AS forced, "
                            + "(SELECT count(*) FROM pg_policies p WHERE p.tablename = c.relname) AS policies FROM pg_class c WHERE c.relname = :t")
                    .param("t", table).query().singleRow();
            assertThat(row.get("enabled")).as(table).isEqualTo(true);
            assertThat(row.get("forced")).as(table).isEqualTo(true);
            assertThat(((Number) row.get("policies")).intValue()).as(table).isGreaterThanOrEqualTo(1);
        }
    }
}
