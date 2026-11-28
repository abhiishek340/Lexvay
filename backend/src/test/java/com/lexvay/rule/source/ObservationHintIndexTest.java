package com.lexvay.rule.source;

import static org.assertj.core.api.Assertions.assertThat;

import com.lexvay.common.AbstractDatabaseTest;
import com.lexvay.common.TenantContext;
import com.lexvay.common.TestTenants;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The read of a rule version's proposed dates is one statement for any number of versions, and both of the lookups it
 * makes can use an index (D-578). Sequential scans are switched off for the plan, because the tables of a test are too
 * small for the planner to prefer an index; what is shown is that an index exists that the statement can use.
 */
class ObservationHintIndexTest extends AbstractDatabaseTest {

    @Autowired TestTenants tenants;
    @Autowired JdbcClient jdbc;
    @Autowired TransactionTemplate transaction;

    @Test
    void theStatementReachesChecksByRuleVersionAndHintsByCheckThroughIndexes() {
        TestTenants.TenantWithUsers tenant = tenants.create("hint-index");
        String ids = "'" + UUID.randomUUID() + "', '" + UUID.randomUUID() + "', '" + UUID.randomUUID() + "'";

        List<String> plan = TenantContext.runAs(tenant.tenantId(), () -> transaction.execute(status -> {
            jdbc.sql("SET LOCAL enable_seqscan = off").update();
            return jdbc.sql("EXPLAIN " + SourceObservationHintRepository.FOR_RULE_VERSIONS.replace(":ids", ids)).query(String.class).list();
        }));

        assertThat(String.join("\n", plan)).contains("rule_source_check_rule_version_idx").contains("source_observation_hint_check_idx");
    }
}
