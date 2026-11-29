package com.lexvay.rule;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** The SQL of the nightly rule expiry check's queue: one job per tenant, found across tenants. */
@Repository
public class RuleExpiryRepository {

    /**
     * One job per tenant, working on the tenant itself ({@code entity_id}), unless one is already queued or running. Public so
     * the index-usage check can run {@code EXPLAIN} on exactly what the application runs.
     */
    public static final String ENQUEUE = """
            INSERT INTO job (tenant_id, type, entity_id, payload)
            SELECT t.id, 'CHECK_RULE_EXPIRY', t.id, '{}'::jsonb FROM tenant t
            WHERE NOT EXISTS (SELECT 1 FROM job j WHERE j.type = 'CHECK_RULE_EXPIRY' AND j.status IN ('QUEUED', 'RUNNING')
                              AND j.entity_id = t.id)
            RETURNING id""";

    private final JdbcClient jdbc;

    public RuleExpiryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Queues the check of every tenant, under the transaction-local worker flag that opens the read of the tenant table and the
     * insert into the job table and nothing else (D-013, V040). Returns how many jobs were queued.
     */
    @Transactional
    public int enqueueDue() {
        jdbc.sql("SELECT set_config('lexvay.worker', 'on', true)").query().singleRow();
        return jdbc.sql(ENQUEUE).query(UUID.class).list().size();
    }
}
