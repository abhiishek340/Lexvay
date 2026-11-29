package com.lexvay.rule;

import static com.lexvay.common.TestCsrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.lexvay.assessment.AbstractAssessmentTest;
import com.lexvay.audit.AuditRepository;
import com.lexvay.common.MutableClock;
import com.lexvay.common.TenantContext;
import com.lexvay.job.JobRepository;
import com.lexvay.job.JobStatus;
import com.lexvay.job.JobType;
import com.lexvay.review.ReviewFixtures;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/**
 * LAW-7, the nightly check (D-819): with the clock fixed on a day, the job reopens a signed determination whose rule version's end
 * date has been reached, once and with one event, and never again for the same cause. It also catches a status that is not final
 * which was recorded without reopening anything.
 */
@Import(MutableClock.Config.class)
class RuleExpiryJobTest extends AbstractAssessmentTest {

    @Autowired MutableClock clock;
    @Autowired JobRepository jobs;
    @Autowired RuleVersionRepository ruleVersions;
    @Autowired RuleExpiryRepository expiry;
    @Autowired AuditRepository audit;
    @Autowired JdbcClient jdbc;

    private ReviewFixtures.Scenario scenario;
    private UUID determinationId;

    @BeforeEach
    void signedCalifornia() {
        clock.set(Instant.parse("2026-11-28T12:00:00Z"));
        var reviews = new ReviewFixtures(mvc, json, fx);
        scenario = reviews.californiaScenario(t, "expiry");
        reviews.decideAll(t, scenario);
        determinationId = UUID.fromString(fx.read(reviews.sign(t.signer(), scenario.programId(), "CA", "MEETS")).get("id").asString());
    }

    private <T> T inTenant(Supplier<T> action) {
        return TenantContext.runAs(t.tenantId(), action);
    }

    private void on(String day) {
        clock.set(Instant.parse(day + "T00:30:00Z"));
    }

    private void recordInForceUntil(String endDate) throws Exception {
        var body = Map.of("legalStatus", "IN_FORCE", "effectiveFrom", "2026-01-01", "effectiveTo", endDate, "datesBasis", "Fictional Bulletin notice");
        assertThat(mvc.post().uri("/api/v1/rule-versions/" + scenario.ruleVersionId() + "/status").with(user(t.reviewer())).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)).exchange()).hasStatus(200);
    }

    /** Queues the tenant's check as the scheduler does and runs every queued job; returns the status the job ended in. */
    private JobStatus runTheNightlyCheck() {
        UUID jobId = inTenant(() -> jobs.enqueue(JobType.CHECK_RULE_EXPIRY, t.tenantId(), Map.of()));
        runner.runPending();
        return inTenant(() -> jobs.findById(jobId).orElseThrow().status());
    }

    private String statusOfDetermination() {
        return inTenant(() -> jdbc.sql("SELECT status FROM determination WHERE id = :id").param("id", determinationId).query(String.class).single());
    }

    private List<UUID> ruleStatusEvents() {
        return inTenant(() -> jdbc.sql("SELECT id FROM change_event WHERE kind = 'RULE_STATUS'").query(UUID.class).list());
    }

    private long reopeningEntries() {
        return inTenant(() -> jdbc.sql("SELECT count(*) FROM audit_log WHERE action = 'DETERMINATION_REOPENED' AND entity_id = :id")
                .param("id", determinationId).query(Long.class).single());
    }

    @Test
    void theJobReopensOnTheDayTheEndDateIsReachedOnceAndANewRunChangesNothing() throws Exception {
        recordInForceUntil("2027-05-01");
        assertThat(statusOfDetermination()).as("still in force on the day it was recorded").isEqualTo("SIGNED");

        on("2027-04-30");
        assertThat(runTheNightlyCheck()).isEqualTo(JobStatus.DONE);
        assertThat(statusOfDetermination()).as("the day before the end date").isEqualTo("SIGNED");
        assertThat(ruleStatusEvents()).isEmpty();

        on("2027-05-01");
        assertThat(runTheNightlyCheck()).isEqualTo(JobStatus.DONE);

        assertThat(statusOfDetermination()).as("the end date is exclusive: out of force from that day").isEqualTo("REOPENED");
        assertThat(ruleStatusEvents()).hasSize(1);
        UUID eventId = ruleStatusEvents().get(0);
        Map<String, Object> event = inTenant(() -> jdbc.sql("SELECT kind, status, old_id, new_id, rule_status, rule_status_on, rule_version_status_id, created_by "
                + "FROM change_event WHERE id = :id").param("id", eventId).query().singleRow());
        assertThat(event).containsEntry("kind", "RULE_STATUS").containsEntry("status", "OPEN").containsEntry("old_id", scenario.ruleVersionId())
                .containsEntry("new_id", scenario.ruleVersionId()).containsEntry("rule_status", "EXPIRED").containsEntry("created_by", null);
        assertThat(event.get("rule_status_on").toString()).isEqualTo("2027-05-01");
        UUID statusRow = inTenant(() -> jdbc.sql("SELECT id FROM rule_version_status WHERE rule_version_id = :id AND effective_to IS NOT NULL")
                .param("id", scenario.ruleVersionId()).query(UUID.class).single());
        assertThat(event.get("rule_version_status_id")).isEqualTo(statusRow);

        var created = inTenant(() -> audit.forEntity(eventId));
        assertThat(created).singleElement().satisfies(e -> {
            assertThat(e.action()).isEqualTo("CHANGE_EVENT_CREATED");
            assertThat(e.userId()).as("the job is the system").isNull();
            assertThat(e.detail()).containsEntry("kind", "RULE_STATUS").containsEntry("ruleStatus", "EXPIRED")
                    .containsEntry("ruleStatusOn", "2027-05-01").containsEntry("reopenedDeterminations", 1);
        });
        assertThat(reopeningEntries()).isOne();

        on("2027-05-02");
        assertThat(runTheNightlyCheck()).isEqualTo(JobStatus.DONE);
        assertThat(runTheNightlyCheck()).isEqualTo(JobStatus.DONE);
        assertThat(ruleStatusEvents()).as("the same cause is never recorded twice").containsExactly(eventId);
        assertThat(reopeningEntries()).as("and the determination is never reopened twice").isOne();
        assertThat(inTenant(() -> audit.forEntity(eventId))).hasSize(1);

        var register = fx.read(mvc.get().uri("/api/v1/determinations/register?current=false").with(user(t.reviewer())).exchange());
        assertThat(register.get(0).get("status").asString()).isEqualTo("REOPENED");
        assertThat(register.get(0).get("ruleNoLongerInForce").get("status").asString()).isEqualTo("EXPIRED");
        assertThat(register.get(0).get("ruleNoLongerInForce").get("on").asString()).isEqualTo("2027-05-01");
    }

    @Test
    void theJobAlsoReopensWhereAStatusThatIsNotFinalWasRecordedWithoutReopeningAnything() {
        inTenant(() -> {
            ruleVersions.insertStatus(t.tenantId(), scenario.ruleVersionId(),
                    new LegalPosition(LegalStatus.REPEALED, LocalDate.of(2026, 1, 1), null, null, null, "Recorded before LAW-7"), t.reviewer().id());
            return null;
        });
        assertThat(statusOfDetermination()).as("nothing reopened it when it was written").isEqualTo("SIGNED");

        assertThat(runTheNightlyCheck()).isEqualTo(JobStatus.DONE);

        assertThat(statusOfDetermination()).isEqualTo("REOPENED");
        UUID eventId = ruleStatusEvents().get(0);
        var created = inTenant(() -> audit.forEntity(eventId)).get(0);
        assertThat(created.detail()).containsEntry("ruleStatus", "REPEALED").containsEntry("ruleStatusOn", "2026-11-28");
        assertThat(ruleStatusEvents()).hasSize(1);
    }

    @Test
    void aRuleStillInForceIsLeftAlone() {
        on("2030-01-01");

        assertThat(runTheNightlyCheck()).isEqualTo(JobStatus.DONE);

        assertThat(statusOfDetermination()).isEqualTo("SIGNED");
        assertThat(ruleStatusEvents()).isEmpty();
    }

    @Test
    void theSchedulerQueuesOneJobForTheTenantAndNotASecond() {
        expiry.enqueueDue();
        expiry.enqueueDue();

        long queued = inTenant(() -> jdbc.sql("SELECT count(*) FROM job WHERE type = 'CHECK_RULE_EXPIRY' AND status = 'QUEUED' AND entity_id = :id")
                .param("id", t.tenantId()).query(Long.class).single());
        assertThat(queued).isOne();
        runner.runPending();
        assertThat(inTenant(() -> jdbc.sql("SELECT count(*) FROM job WHERE type = 'CHECK_RULE_EXPIRY' AND status = 'DONE' AND entity_id = :id")
                .param("id", t.tenantId()).query(Long.class).single())).isOne();
        JsonNode none = fx.read(mvc.get().uri("/api/v1/change-events").with(user(t.reviewer())).exchange());
        assertThat(none).extracting(e -> e.get("kind").asString()).doesNotContain("RULE_STATUS");
    }
}
