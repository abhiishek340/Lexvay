package com.lexvay.academic;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Queues a sync for every academic source that is due (AC-2). Off unless {@code lexvay.academic.enabled} is true, so tests,
 * the demo and a developer's laptop read no folder and open no connection on their own. The job poller then runs the
 * queued jobs like any others. Several instances may run it: a source with a job already queued is skipped.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(name = "lexvay.academic.enabled", havingValue = "true")
public class AcademicSourceScheduler {

    private static final Logger log = LoggerFactory.getLogger(AcademicSourceScheduler.class);

    private final AcademicSourceRepository sources;

    public AcademicSourceScheduler(AcademicSourceRepository sources) {
        this.sources = sources;
    }

    @Scheduled(fixedDelayString = "${lexvay.academic.poll-interval-ms:60000}")
    void poll() {
        int queued = sources.enqueueDue();
        if (queued > 0) {
            log.info("Queued {} academic source sync(s)", queued);
        }
    }
}
