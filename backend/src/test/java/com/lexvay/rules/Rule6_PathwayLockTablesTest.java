package com.lexvay.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.lexvay.assessment.AbstractAssessmentTest;
import com.lexvay.common.DatabaseAccess;
import com.lexvay.common.TenantContext;
import com.lexvay.review.ReviewFixtures;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Product rules 5 and 7 for the two tables that record the pathway an assessment was run against and a determination is
 * locked to (AC-1b): rows are appended and never changed, and another tenant, or none, sees and writes nothing.
 */
class Rule6_PathwayLockTablesTest extends AbstractAssessmentTest {

    static final List<String> TABLES = List.of("assessment_pathway_group", "determination_pathway_group");

    /** The schema owner: it holds every privilege, so only the trigger refuses an UPDATE or DELETE (the service's role cannot even try, SEC-5). */
    JdbcClient jdbc;
    @Autowired
    void useOwner(DatabaseAccess access) {
        jdbc = access.owner();
    }

    UUID assessmentId;
    UUID determinationId;
    UUID groupId;
    UUID otherTenantId;

    @BeforeEach
    void signedDetermination() {
        var rf = new ReviewFixtures(mvc, json, fx);
        var s = rf.californiaScenario(t, "lock tables");
        rf.decideAll(t, s);
        assessmentId = s.assessmentId();
        determinationId = UUID.fromString(fx.read(rf.sign(t.signer(), s.programId(), "CA", "MEETS")).get("id").asString());
        groupId = fx.pathwayGroupIds(t, s.programId()).get(0);
        otherTenantId = tenants.create("pathway-lock-isolation").tenantId();
    }

    private long count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }

    private void refuses(String sql) {
        assertThatThrownBy(() -> TenantContext.runAs(t.tenantId(), () -> jdbc.sql(sql)
                .param("a", assessmentId).param("d", determinationId).param("g", groupId).update())).hasMessageContaining("immutable");
    }

    @Test
    void rowsAreAppendedAndNeverChangedOrDeleted() {
        refuses("UPDATE assessment_pathway_group SET pathway_group_id = pathway_group_id WHERE assessment_id = :a");
        refuses("DELETE FROM assessment_pathway_group WHERE assessment_id = :a");
        refuses("UPDATE determination_pathway_group SET pathway_group_id = pathway_group_id WHERE determination_id = :d");
        refuses("DELETE FROM determination_pathway_group WHERE determination_id = :d AND pathway_group_id = :g");
        TenantContext.runAs(t.tenantId(), () -> {
            TABLES.forEach(table -> assertThat(count(table)).as(table).isEqualTo(2));
            return null;
        });
    }

    @Test
    void anotherTenantSeesNoRowAndWritesNone() {
        TenantContext.runAs(otherTenantId, () -> {
            TABLES.forEach(table -> assertThat(count(table)).as(table).isZero());
            assertThatThrownBy(() -> jdbc.sql("INSERT INTO assessment_pathway_group (assessment_id, pathway_group_id, tenant_id) VALUES (:a, :g, :t)")
                    .param("a", assessmentId).param("g", groupId).param("t", t.tenantId()).update()).isInstanceOf(DataAccessException.class);
            return null;
        });
    }

    @Test
    void noTenantSeesNoRowAndWritesNone() {
        TenantContext.runWithoutTenant(() -> {
            TABLES.forEach(table -> assertThat(count(table)).as(table).isZero());
            assertThatThrownBy(() -> jdbc.sql("INSERT INTO determination_pathway_group (determination_id, pathway_group_id, tenant_id) VALUES (:d, :g, :t)")
                    .param("d", determinationId).param("g", groupId).param("t", t.tenantId()).update()).isInstanceOf(DataAccessException.class);
            return null;
        });
    }

    @Test
    void everyTableForcesRowLevelSecurityWithAPolicy() {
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
