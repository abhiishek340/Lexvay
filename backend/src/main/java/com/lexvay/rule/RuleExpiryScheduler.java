package com.lexvay.rule;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Queues the nightly expiry check of every tenant (LAW-7, D-819), shortly after the UTC date changes: a rule whose end date is
 * today is out of force from the start of today (D-556). It reads and writes only this database, so unlike the monitors it is on
 * unless {@code lexvay.rule-expiry.enabled} says otherwise; tests and the one-shot seed and evaluation runs turn it off. The job
 * poller then runs the queued jobs like any others. Several instances may run it: a tenant with a job already queued is skipped.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(name = "lexvay.rule-expiry.enabled", havingValue = "true", matchIfMissing = true)
public class RuleExpiryScheduler {

    private static final Logger log = LoggerFactory.getLogger(RuleExpiryScheduler.class);

    private final RuleExpiryRepository expiry;

    public RuleExpiryScheduler(RuleExpiryRepository expiry) {
        this.expiry = expiry;
    }

    @Scheduled(cron = "${lexvay.rule-expiry.cron:0 30 0 * * *}", zone = "UTC")
    void poll() {
        int queued = expiry.enqueueDue();
        if (queued > 0) {
            log.info("Queued {} rule expiry check(s)", queued);
        }
    }
}
