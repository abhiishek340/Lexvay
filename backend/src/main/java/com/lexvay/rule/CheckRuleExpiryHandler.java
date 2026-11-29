package com.lexvay.rule;

import com.lexvay.change.ChangeService;
import com.lexvay.job.Job;
import com.lexvay.job.JobHandler;
import com.lexvay.job.JobResult;
import com.lexvay.job.JobType;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * The nightly check of one tenant (LAW-7, D-819): a signed determination whose rule version is out of force today, because its end
 * date has been reached or a status that is not final was recorded without the determination being reopened, is reopened with one
 * change event per version. Today is the injected clock's date, so a test fixes it. The handler is idempotent without a record of its
 * own: a reopened determination is no longer SIGNED, so a second run finds nothing, makes no event and audits nothing.
 */
@Component
public class CheckRuleExpiryHandler implements JobHandler {

    private static final Logger log = LoggerFactory.getLogger(CheckRuleExpiryHandler.class);

    private final ChangeService changes;
    private final Clock clock;

    public CheckRuleExpiryHandler(ChangeService changes, Clock clock) {
        this.changes = changes;
        this.clock = clock;
    }

    @Override
    public JobType type() {
        return JobType.CHECK_RULE_EXPIRY;
    }

    @Override
    public Optional<JobResult> handle(Job job, Map<String, Object> payload) {
        int reopened = changes.onRuleExpiryChecked(LocalDate.now(clock));
        if (reopened > 0) {
            log.info("Reopened {} signed determination(s) whose rule is no longer in force", reopened);
        }
        return Optional.empty();
    }
}
