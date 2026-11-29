package com.lexvay.rule;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The nightly rule expiry check's queue: one job per tenant, found across tenants by a database function. */
@Repository
public class RuleExpiryRepository {

    private final JdbcClient jdbc;

    public RuleExpiryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Queues the check of every tenant, unless one is already queued or running, through {@code worker_enqueue_rule_expiry}
     * (V040, SEC-5's kind of door: a SECURITY DEFINER function that reads only the tenants' ids and answers with a count). Returns
     * how many jobs were queued.
     */
    public int enqueueDue() {
        return jdbc.sql("SELECT worker_enqueue_rule_expiry()").query(Integer.class).single();
    }
}
