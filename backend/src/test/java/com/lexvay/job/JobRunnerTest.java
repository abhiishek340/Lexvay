package com.lexvay.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.lexvay.audit.AuditRepository;
import com.lexvay.common.AbstractDatabaseTest;
import com.lexvay.common.TenantContext;
import com.lexvay.common.TestTenants;
import com.lexvay.observability.LexvayMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(OutputCaptureExtension.class)
class JobRunnerTest extends AbstractDatabaseTest {

    @Autowired JobRepository jobs;
    @Autowired JobDeadlines deadlines;
    @Autowired JobRunner runner;
    @Autowired TestTenants tenants;
    @Autowired TransactionTemplate transaction;
    @Autowired AuditRepository audit;
    @Autowired MockMvcTester mvc;
    @Autowired JdbcClient jdbc;
    @Autowired ObjectMapper json;
    @Autowired LexvayMetrics metrics;
    @Autowired MeterRegistry registry;

    /** A handler that records the tenant it ran under and fails a configurable number of times. */
    static class ProbeHandler implements JobHandler {
        final AtomicInteger calls = new AtomicInteger();
        final AtomicInteger failedForGood = new AtomicInteger();
        volatile UUID failedEntity;
        volatile UUID failedUnderTenant;
        volatile UUID seenTenant;
        volatile String seenJobId;
        volatile String failureMessage = "transient failure";
        volatile int failTimes;
        volatile boolean permanent;
        volatile Optional<JobResult> result = Optional.empty();

        @Override public JobType type() { return JobType.GENERATE_REPORT; }

        @Override public void onFailed(Job job) {
            failedForGood.incrementAndGet();
            failedEntity = job.entityId();
            failedUnderTenant = TenantContext.require();
        }

        @Override public Optional<JobResult> handle(Job job, Map<String, Object> payload) {
            calls.incrementAndGet();
            seenTenant = TenantContext.require();
            seenJobId = MDC.get("jobId");
            if (permanent) {
                throw new PermanentJobFailure("bad input");
            }
            if (failTimes > 0) {
                failTimes--;
                throw new IllegalStateException(failureMessage);
            }
            return result;
        }
    }

    /** The queue is shared by every test in the JVM; start each test with nothing left to claim. */
    @BeforeEach
    void drainQueue() {
        runner.runPending();
    }

    private JobRunner runnerWith(ProbeHandler probe) {
        return new JobRunner(jobs, List.of(probe), transaction, json, auditService(), metrics, 3, deadlines);
    }

    private com.lexvay.audit.AuditService auditService() {
        return new com.lexvay.audit.AuditService(audit);
    }

    @Test
    void handlerRunsUnderTheJobsTenantAndJobEndsDone() {
        var t = tenants.create("jobs");
        var probe = new ProbeHandler();
        UUID jobId = TenantContext.runAs(t.tenantId(), () -> jobs.enqueue(JobType.GENERATE_REPORT, UUID.randomUUID(), Map.of("k", "v")));

        runnerWith(probe).runPending();

        assertThat(probe.calls.get()).isEqualTo(1);
        assertThat(probe.seenTenant).isEqualTo(t.tenantId());
        Job job = TenantContext.runAs(t.tenantId(), () -> jobs.findById(jobId)).orElseThrow();
        assertThat(job.status()).isEqualTo(JobStatus.DONE);
        assertThat(job.attempts()).isEqualTo(1);
        assertThat(job.error()).isNull();
        assertThat(probe.failedForGood.get()).isZero();
    }

    @Test
    void aResultIsStoredWithTheCompletionAndRoundTripsThroughTheRepositoryAndTheApi() throws Exception {
        var t = tenants.create("jobs");
        var probe = new ProbeHandler();
        probe.result = Optional.of(new ProposeFactsResult(8, 2));
        UUID jobId = TenantContext.runAs(t.tenantId(), () -> jobs.enqueue(JobType.GENERATE_REPORT, UUID.randomUUID(), Map.of()));

        runnerWith(probe).runPending();

        Job job = TenantContext.runAs(t.tenantId(), () -> jobs.findById(jobId)).orElseThrow();
        assertThat(job.status()).isEqualTo(JobStatus.DONE);
        assertThat(job.result()).isEqualTo(new ProposeFactsResult(8, 2));
        var stored = TenantContext.runAs(t.tenantId(), () -> jdbc.sql("SELECT result::text FROM job WHERE id = :id").param("id", jobId)
                .query(String.class).single());
        assertThat(json.readTree(stored)).isEqualTo(json.readTree("{\"type\":\"PROPOSE_ACADEMIC_FACTS\",\"proposed\":8,\"dropped\":2}"));
        var view = mvc.get().uri("/api/v1/jobs/" + jobId).with(user(t.contributor())).exchange();
        assertThat(view).hasStatus(200);
        var result = json.readTree(view.getResponse().getContentAsString()).get("result");
        assertThat(result.get("type").asString()).isEqualTo(JobType.PROPOSE_ACADEMIC_FACTS.name());
        assertThat(result.get("proposed").asInt()).isEqualTo(8);
        assertThat(result.get("dropped").asInt()).isEqualTo(2);
    }

    @Test
    void aJobWithoutAResultHasNullAndSoDoesAFailedJob() throws Exception {
        var t = tenants.create("jobs");
        var done = new ProbeHandler();
        UUID doneJob = TenantContext.runAs(t.tenantId(), () -> jobs.enqueue(JobType.GENERATE_REPORT, UUID.randomUUID(), Map.of()));
        runnerWith(done).runPending();
        var failing = new ProbeHandler();
        failing.permanent = true;
        failing.result = Optional.of(new ProposeFactsResult(1, 1));
        UUID failedJob = TenantContext.runAs(t.tenantId(), () -> jobs.enqueue(JobType.GENERATE_REPORT, UUID.randomUUID(), Map.of()));
        runnerWith(failing).runPending();

        for (UUID id : List.of(doneJob, failedJob)) {
            assertThat(TenantContext.runAs(t.tenantId(), () -> jobs.findById(id)).orElseThrow().result()).isNull();
            var view = mvc.get().uri("/api/v1/jobs/" + id).with(user(t.contributor())).exchange();
            assertThat(json.readTree(view.getResponse().getContentAsString()).get("result").isNull()).isTrue();
        }
        assertThat(TenantContext.runAs(t.tenantId(), () -> jobs.findById(failedJob)).orElseThrow().status()).isEqualTo(JobStatus.FAILED);
    }

    @Test
    void aResultIsKeptOnlyOnADoneJobAndIsAnObjectNamingItsType() {
        var t = tenants.create("jobs");
        UUID jobId = TenantContext.runAs(t.tenantId(), () -> jobs.enqueue(JobType.GENERATE_REPORT, UUID.randomUUID(), Map.of()));

        assertThatThrownBy(() -> TenantContext.runAs(t.tenantId(), () -> jdbc.sql("UPDATE job SET result = '{\"type\":\"X\"}' WHERE id = :id")
                .param("id", jobId).update())).isInstanceOf(DataAccessException.class);
        TenantContext.runAs(t.tenantId(), () -> jobs.markDone(jobId, Optional.empty()));
        assertThatThrownBy(() -> TenantContext.runAs(t.tenantId(), () -> jdbc.sql("UPDATE job SET result = '[1]' WHERE id = :id")
                .param("id", jobId).update())).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> TenantContext.runAs(t.tenantId(), () -> jdbc.sql("UPDATE job SET result = '{\"proposed\":1}' WHERE id = :id")
                .param("id", jobId).update())).isInstanceOf(DataAccessException.class);
    }

    @Test
    void transientFailuresRetryUpToThreeAttemptsThenFailAndAudit() {
        var t = tenants.create("jobs");
        var probe = new ProbeHandler();
        probe.failTimes = 5;
        UUID jobId = TenantContext.runAs(t.tenantId(), () -> jobs.enqueue(JobType.GENERATE_REPORT, UUID.randomUUID(), Map.of()));
        var r = runnerWith(probe);

        assertThat(r.runOne()).isTrue();
        Job afterFirst = TenantContext.runAs(t.tenantId(), () -> jobs.findById(jobId)).orElseThrow();
        assertThat(afterFirst.status()).isEqualTo(JobStatus.QUEUED);
        assertThat(afterFirst.attempts()).isEqualTo(1);
        assertThat(afterFirst.error()).isEqualTo("transient failure");
        assertThat(probe.failedForGood.get()).as("a retried attempt is not a failure for good").isZero();

        assertThat(r.runOne()).isTrue();
        assertThat(probe.failedForGood.get()).isZero();
        assertThat(r.runOne()).isTrue();
        assertThat(probe.failedForGood.get()).as("told once, after the last attempt").isEqualTo(1);
        Job finalState = TenantContext.runAs(t.tenantId(), () -> jobs.findById(jobId)).orElseThrow();
        assertThat(finalState.status()).isEqualTo(JobStatus.FAILED);
        assertThat(finalState.attempts()).isEqualTo(3);
        assertThat(probe.calls.get()).isEqualTo(3);
        assertThat(r.runOne()).as("nothing left to claim").isFalse();

        var entries = TenantContext.runAs(t.tenantId(), () -> audit.forEntity(jobId));
        assertThat(entries).extracting(e -> e.action()).containsExactly("JOB_FAILED");
        assertThat(entries.get(0).userId()).isNull();
    }

    @Test
    void permanentFailureFailsOnFirstAttempt() {
        var t = tenants.create("jobs");
        var probe = new ProbeHandler();
        probe.permanent = true;
        UUID jobId = TenantContext.runAs(t.tenantId(), () -> jobs.enqueue(JobType.GENERATE_REPORT, UUID.randomUUID(), Map.of()));
        runnerWith(probe).runPending();
        Job job = TenantContext.runAs(t.tenantId(), () -> jobs.findById(jobId)).orElseThrow();
        assertThat(job.status()).isEqualTo(JobStatus.FAILED);
        assertThat(job.attempts()).isEqualTo(1);
        assertThat(job.error()).isEqualTo("bad input");
        assertThat(probe.failedForGood.get()).isEqualTo(1);
        assertThat(probe.failedEntity).isEqualTo(job.entityId());
        assertThat(probe.failedUnderTenant).isEqualTo(t.tenantId());
    }

    @Test
    void jobWithoutHandlerFailsCleanly() {
        var t = tenants.create("jobs");
        UUID jobId = TenantContext.runAs(t.tenantId(), () -> jobs.enqueue(JobType.RERUN_CHANGE, UUID.randomUUID(), Map.of()));
        new JobRunner(jobs, List.of(), transaction, json, auditService(), metrics, 3, deadlines).runPending();
        Job job = TenantContext.runAs(t.tenantId(), () -> jobs.findById(jobId)).orElseThrow();
        assertThat(job.status()).isEqualTo(JobStatus.FAILED);
        assertThat(job.error()).contains("No handler registered");
    }

    private long outcomes(String outcome) {
        var timer = registry.find("lexvay.job.duration").tags("type", "GENERATE_REPORT", "outcome", outcome).timer();
        return timer == null ? 0 : timer.count();
    }

    @Test
    void theJobIdIsInTheLogContextWhileTheHandlerRunsAndGoneAfter() {
        var t = tenants.create("jobs");
        var probe = new ProbeHandler();
        UUID jobId = TenantContext.runAs(t.tenantId(), () -> jobs.enqueue(JobType.GENERATE_REPORT, UUID.randomUUID(), Map.of()));

        runnerWith(probe).runPending();

        assertThat(probe.seenJobId).isEqualTo(jobId.toString());
        assertThat(MDC.get("jobId")).isNull();
        assertThat(MDC.get("tenantId")).isNull();
    }

    @Test
    void runWhileStopsClaimingWhenToldToButTheStartedJobFinishes() {
        var t = tenants.create("jobs");
        var probe = new ProbeHandler();
        UUID first = TenantContext.runAs(t.tenantId(), () -> jobs.enqueue(JobType.GENERATE_REPORT, UUID.randomUUID(), Map.of()));
        UUID second = TenantContext.runAs(t.tenantId(), () -> jobs.enqueue(JobType.GENERATE_REPORT, UUID.randomUUID(), Map.of()));
        AtomicInteger asked = new AtomicInteger();

        int processed = runnerWith(probe).runWhile(() -> asked.getAndIncrement() < 1);

        assertThat(processed).isEqualTo(1);
        assertThat(TenantContext.runAs(t.tenantId(), () -> jobs.findById(first)).orElseThrow().status()).isEqualTo(JobStatus.DONE);
        assertThat(TenantContext.runAs(t.tenantId(), () -> jobs.findById(second)).orElseThrow().status()).isEqualTo(JobStatus.QUEUED);
        assertThat(runnerWith(probe).runPending()).isEqualTo(1);
    }

    @Test
    void doneRetriedAndFailedAttemptsAreCountedByOutcome() {
        var t = tenants.create("jobs");
        var probe = new ProbeHandler();
        probe.failTimes = 5;
        TenantContext.runAs(t.tenantId(), () -> jobs.enqueue(JobType.GENERATE_REPORT, UUID.randomUUID(), Map.of()));
        long done = outcomes("done");
        long retried = outcomes("retried");
        long failed = outcomes("failed");

        runnerWith(probe).runPending();

        assertThat(outcomes("retried") - retried).isEqualTo(2);
        assertThat(outcomes("failed") - failed).isEqualTo(1);
        probe.failTimes = 0;
        TenantContext.runAs(t.tenantId(), () -> jobs.enqueue(JobType.GENERATE_REPORT, UUID.randomUUID(), Map.of()));
        runnerWith(probe).runPending();
        assertThat(outcomes("done") - done).isEqualTo(1);
    }

    @Test
    void failureMessagesGoToTheJobRowAndNeverToTheLog(CapturedOutput output) {
        var t = tenants.create("jobs");
        var probe = new ProbeHandler();
        probe.failTimes = 5;
        probe.failureMessage = "model said: SECRET quote from a syllabus";
        UUID jobId = TenantContext.runAs(t.tenantId(), () -> jobs.enqueue(JobType.GENERATE_REPORT, UUID.randomUUID(), Map.of()));

        runnerWith(probe).runPending();

        assertThat(TenantContext.runAs(t.tenantId(), () -> jobs.findById(jobId)).orElseThrow().error())
                .isEqualTo("model said: SECRET quote from a syllabus");
        assertThat(output.getAll()).contains("will retry", "failed permanently", "java.lang.IllegalStateException")
                .doesNotContain("SECRET quote");
    }

    @Test
    void theJobTablesRowLevelSecurityIsTheSameWithAResultColumnAndAResultIsAnotherTenantsNothing() {
        var a = tenants.create("alpha");
        var b = tenants.create("beta");
        var probe = new ProbeHandler();
        probe.result = Optional.of(new ProposeFactsResult(3, 1));
        UUID jobId = TenantContext.runAs(a.tenantId(), () -> jobs.enqueue(JobType.GENERATE_REPORT, UUID.randomUUID(), Map.of()));
        runnerWith(probe).runPending();

        assertThat(jdbc.sql("SELECT policyname FROM pg_policies WHERE tablename = 'job' ORDER BY policyname").query(String.class).list())
                .containsExactly("tenant_isolation", "worker_claim_select", "worker_claim_update", "worker_enqueue_insert");
        assertThat(jdbc.sql("SELECT relrowsecurity AND relforcerowsecurity FROM pg_class WHERE relname = 'job'").query(Boolean.class).single())
                .isTrue();
        assertThat(TenantContext.runAs(b.tenantId(), () -> jobs.findById(jobId))).isEmpty();
        assertThat(TenantContext.runAs(a.tenantId(), () -> jobs.findById(jobId)).orElseThrow().result()).isEqualTo(new ProposeFactsResult(3, 1));
        assertThat(mvc.get().uri("/api/v1/jobs/" + jobId).with(user(b.admin())).exchange()).hasStatus(404);
    }

    @Test
    void jobsAreTenantScopedThroughTheApi() throws Exception {
        var a = tenants.create("alpha");
        var b = tenants.create("beta");
        UUID jobId = TenantContext.runAs(a.tenantId(), () -> jobs.enqueue(JobType.GENERATE_REPORT, UUID.randomUUID(), Map.of()));
        assertThat(mvc.get().uri("/api/v1/jobs/" + jobId).with(user(b.admin())).exchange()).hasStatus(404);
        var own = mvc.get().uri("/api/v1/jobs/" + jobId).with(user(a.admin())).exchange();
        assertThat(own).hasStatus(200);
        assertThat(json.readTree(own.getResponse().getContentAsString()).get("status").asString()).isEqualTo("QUEUED");
    }

    private JobRunner runnerWithDeadline(JobHandler handler, Duration deadline) {
        return new JobRunner(jobs, List.of(handler), transaction, json, auditService(), metrics, 3, new JobDeadlines(deadline, Map.of()));
    }

    /** A handler that writes a row, as a job does, and then does not come back until told to, or for as long as it chooses. */
    private final class StuckHandler implements JobHandler {
        final AtomicInteger failedForGood = new AtomicInteger();
        final CountDownLatch finished = new CountDownLatch(1);
        volatile boolean ignoreInterrupt;
        volatile long stuckMillis = 60_000;
        volatile UUID entity;

        @Override public JobType type() { return JobType.GENERATE_REPORT; }

        @Override public Optional<JobResult> handle(Job job, Map<String, Object> payload) {
            entity = jobs.enqueue(JobType.EXTRACT_REQUIREMENTS, UUID.randomUUID(), Map.of());
            long until = System.nanoTime() + stuckMillis * 1_000_000;
            try {
                while (System.nanoTime() < until) {
                    try {
                        Thread.sleep(20);
                    } catch (InterruptedException e) {
                        if (!ignoreInterrupt) {
                            throw new IllegalStateException(e);
                        }
                    }
                }
                return Optional.empty();
            } finally {
                finished.countDown();
            }
        }

        @Override public void onFailed(Job job) {
            failedForGood.incrementAndGet();
        }
    }

    private long queued(UUID tenantId, JobType type) {
        return TenantContext.runAs(tenantId, () -> jdbc.sql("SELECT count(*) FROM job WHERE type = :type AND status = 'QUEUED'")
                .param("type", type.name()).query(Long.class).single());
    }

    /** SEC-14: one thread runs the jobs of every tenant, so a job that does not return must not keep it. */
    @Test
    void aJobThatRunsPastItsDeadlineFailsForGoodAndTheRunnerIsFreeAtOnce() throws Exception {
        var t = tenants.create("jobs");
        var stuck = new StuckHandler();
        UUID jobId = TenantContext.runAs(t.tenantId(), () -> jobs.enqueue(JobType.GENERATE_REPORT, UUID.randomUUID(), Map.of()));
        long before = queued(t.tenantId(), JobType.EXTRACT_REQUIREMENTS);

        long started = System.nanoTime();
        runnerWithDeadline(stuck, Duration.ofMillis(300)).runPending();
        long tookMillis = (System.nanoTime() - started) / 1_000_000;

        assertThat(tookMillis).as("the runner did not wait for the handler's 60 seconds").isLessThan(10_000);
        Job job = TenantContext.runAs(t.tenantId(), () -> jobs.findById(jobId)).orElseThrow();
        assertThat(job.status()).isEqualTo(JobStatus.FAILED);
        assertThat(job.error()).contains("ran longer than").contains("GENERATE_REPORT");
        assertThat(job.attempts()).as("a job that took too long is not run again").isEqualTo(1);
        assertThat(stuck.failedForGood.get()).isEqualTo(1);
        assertThat(stuck.finished.await(5, TimeUnit.SECONDS)).as("the abandoned handler was interrupted").isTrue();
        assertThat(queued(t.tenantId(), JobType.EXTRACT_REQUIREMENTS)).as("what it wrote was rolled back").isEqualTo(before);
        var failed = TenantContext.runAs(t.tenantId(), () -> audit.forEntity(jobId));
        assertThat(failed).extracting(e -> e.action()).contains("JOB_FAILED");
    }

    @Test
    void whatAHandlerThatIgnoresTheInterruptDoesAfterTheDeadlineIsNotCommitted() throws Exception {
        var t = tenants.create("jobs");
        var stuck = new StuckHandler();
        stuck.ignoreInterrupt = true;
        stuck.stuckMillis = 1_200;
        UUID jobId = TenantContext.runAs(t.tenantId(), () -> jobs.enqueue(JobType.GENERATE_REPORT, UUID.randomUUID(), Map.of()));
        long before = queued(t.tenantId(), JobType.EXTRACT_REQUIREMENTS);

        runnerWithDeadline(stuck, Duration.ofMillis(300)).runPending();
        assertThat(stuck.finished.await(10, TimeUnit.SECONDS)).isTrue();
        Thread.sleep(300);

        assertThat(TenantContext.runAs(t.tenantId(), () -> jobs.findById(jobId)).orElseThrow().status()).isEqualTo(JobStatus.FAILED);
        assertThat(queued(t.tenantId(), JobType.EXTRACT_REQUIREMENTS)).as("it came back late; its transaction was rolled back").isEqualTo(before);
    }

    @Test
    void aTypeWithItsOwnDeadlineUsesIt() {
        var deadlines = new JobDeadlines(Duration.ofMinutes(30), Map.of(JobType.CHECK_RULE_SOURCE, Duration.ofMinutes(5)));

        assertThat(deadlines.of(JobType.CHECK_RULE_SOURCE)).isEqualTo(Duration.ofMinutes(5));
        assertThat(deadlines.of(JobType.GENERATE_REPORT)).isEqualTo(Duration.ofMinutes(30));
    }

    @Test
    void theDeadlinesOfTheShippedConfigurationCoverEveryJobType() {
        for (JobType type : JobType.values()) {
            assertThat(this.deadlines.of(type)).as(type.name()).isPositive().isLessThanOrEqualTo(Duration.ofHours(1));
        }
    }

    @Test
    void aJobThatFinishesInTimeIsUntouchedAndAThreadWithoutAJobHasNoDeadline() {
        JobDeadline.check();
        assertThat(JobDeadline.runWithin(Duration.ofMinutes(1), () -> {
            JobDeadline.check();
            return "done";
        })).isEqualTo("done");
        assertThatThrownBy(() -> JobDeadline.runWithin(Duration.ofNanos(-1), () -> {
            JobDeadline.check();
            return null;
        })).isInstanceOf(JobDeadline.Exceeded.class);
        JobDeadline.check();
    }
}
