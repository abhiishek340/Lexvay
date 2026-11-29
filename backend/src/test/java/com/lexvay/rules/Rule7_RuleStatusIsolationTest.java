package com.lexvay.rules;

import static com.lexvay.common.TestCsrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.lexvay.assessment.AbstractAssessmentTest;
import com.lexvay.change.ChangeEventRepository;
import com.lexvay.common.TenantContext;
import com.lexvay.common.TestTenants;
import com.lexvay.job.JobRepository;
import com.lexvay.job.JobType;
import com.lexvay.review.ReviewFixtures;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Product rule 7 for the reopening of a determination whose law is out of force (LAW-7): the event is the tenant's own, another
 * tenant or none sees and writes nothing, and the nightly check of one tenant reaches no other tenant's determination.
 */
class Rule7_RuleStatusIsolationTest extends AbstractAssessmentTest {

    @Autowired JdbcClient jdbc;
    @Autowired ChangeEventRepository changeEvents;
    @Autowired JobRepository jobs;
    @Autowired org.springframework.transaction.support.TransactionTemplate transaction;

    ReviewFixtures.Scenario scenario;
    UUID determinationId;
    UUID eventId;
    TestTenants.TenantWithUsers other;

    @BeforeEach
    void setUp() throws Exception {
        var reviews = new ReviewFixtures(mvc, json, fx);
        scenario = reviews.californiaScenario(t, "isolation");
        reviews.decideAll(t, scenario);
        determinationId = UUID.fromString(fx.read(reviews.sign(t.signer(), scenario.programId(), "CA", "MEETS")).get("id").asString());
        var body = Map.of("legalStatus", "REPEALED", "effectiveFrom", "2026-01-01", "datesBasis", "Fictional notice");
        assertThat(mvc.post().uri("/api/v1/rule-versions/" + scenario.ruleVersionId() + "/status").with(user(t.reviewer())).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)).exchange()).hasStatus(200);
        eventId = TenantContext.runAs(t.tenantId(), () -> jdbc.sql("SELECT id FROM change_event WHERE kind = 'RULE_STATUS'").query(UUID.class).single());
        other = tenants.create("rule-status-other");
    }

    private long ruleStatusEvents() {
        return jdbc.sql("SELECT count(*) FROM change_event WHERE kind = 'RULE_STATUS'").query(Long.class).single();
    }

    @Test
    void theOwnerTenantSeesItsEvent() {
        assertThat(TenantContext.runAs(t.tenantId(), this::ruleStatusEvents)).isOne();
    }

    @Test
    void anotherTenantAndNoTenantSeeNoEvent() {
        assertThat(TenantContext.runAs(other.tenantId(), this::ruleStatusEvents)).isZero();
        assertThat(TenantContext.runWithoutTenant(this::ruleStatusEvents)).isZero();
        assertThat(TenantContext.runAs(other.tenantId(), () -> changeEvents.findViewById(eventId))).isEmpty();
    }

    @Test
    void noTenantAndAnotherTenantCannotWriteAnEventForTheOwner() {
        TenantContext.runWithoutTenant(() -> {
            assertThatThrownBy(() -> changeEvents.insertRuleStatus(t.tenantId(), scenario.ruleVersionId(), "REPEALED", LocalDate.of(2026, 11, 28), null, null))
                    .isInstanceOf(DataAccessException.class);
            return null;
        });
        TenantContext.runAs(other.tenantId(), () -> {
            assertThatThrownBy(() -> changeEvents.insertRuleStatus(t.tenantId(), scenario.ruleVersionId(), "REPEALED", LocalDate.of(2026, 11, 28), null, null))
                    .isInstanceOf(DataAccessException.class);
            return null;
        });
        assertThat(TenantContext.runAs(t.tenantId(), this::ruleStatusEvents)).isOne();
    }

    @Test
    void theEventIsAppendOnlyExceptItsStatus() {
        TenantContext.runAs(t.tenantId(), () -> {
            assertThatThrownBy(() -> jdbc.sql("UPDATE change_event SET rule_status = 'EXPIRED' WHERE id = :id").param("id", eventId).update())
                    .isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> jdbc.sql("DELETE FROM change_event WHERE id = :id").param("id", eventId).update())
                    .isInstanceOf(DataAccessException.class);
            return null;
        });
    }

    @Test
    void theWorkerFlagOpensNoOtherTenantAndTheEnqueueFunctionIsTheOnlyDoorToTheTenantList() {
        TenantContext.runAs(other.tenantId(), () -> {
            transaction.executeWithoutResult(status -> {
                jdbc.sql("SELECT set_config('lexvay.worker', 'on', true)").query().singleRow();
                assertThat(jdbc.sql("SELECT count(*) FROM tenant").query(Long.class).single()).as("only its own row, flag or not").isOne();
            });
            return null;
        });
        assertThat(TenantContext.runWithoutTenant(() -> jdbc.sql("SELECT count(*) FROM tenant").query(Long.class).single())).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM pg_policies WHERE tablename = 'tenant' AND (qual LIKE '%current_setting%' OR with_check LIKE '%current_setting%')")
                .query(Long.class).single()).as("no policy of the tenant table reads a session setting").isZero();

        TenantContext.runWithoutTenant(() -> {
            assertThat(jdbc.sql("SELECT worker_enqueue_rule_expiry()").query(Integer.class).single()).isPositive();
            assertThat(jdbc.sql("SELECT worker_enqueue_rule_expiry()").query(Integer.class).single()).as("none queued twice").isZero();
            return null;
        });
        runner.runPending();
    }

    @Test
    void theNightlyCheckOfOneTenantReachesNoOtherTenantsDeterminations() {
        // The other tenant's determination is signed and its rule is out of force, as an earlier version of the product left them.
        var otherReviews = new ReviewFixtures(mvc, json, fx);
        var otherScenario = otherReviews.californiaScenario(other, "isolation-other");
        otherReviews.decideAll(other, otherScenario);
        UUID otherDetermination = UUID.fromString(fx.read(otherReviews.sign(other.signer(), otherScenario.programId(), "CA", "MEETS")).get("id").asString());
        TenantContext.runAs(other.tenantId(), () -> jdbc.sql("INSERT INTO rule_version_status (tenant_id, rule_version_id, legal_status, recorded_by) "
                + "VALUES (:tenant, :rv, 'REPEALED', :user)").param("tenant", other.tenantId()).param("rv", otherScenario.ruleVersionId())
                .param("user", other.reviewer().id()).update());

        TenantContext.runAs(t.tenantId(), () -> jobs.enqueue(JobType.CHECK_RULE_EXPIRY, t.tenantId(), Map.of()));
        runner.runPending();

        assertThat(statusIn(other, otherDetermination)).as("the other tenant's rule is repealed, but only its own check reopens it").isEqualTo("SIGNED");
        TenantContext.runAs(other.tenantId(), () -> jobs.enqueue(JobType.CHECK_RULE_EXPIRY, other.tenantId(), Map.of()));
        runner.runPending();
        assertThat(statusIn(other, otherDetermination)).isEqualTo("REOPENED");
        assertThat(TenantContext.runAs(t.tenantId(), this::ruleStatusEvents)).as("and it made no event for the owner").isOne();
    }

    private String statusIn(TestTenants.TenantWithUsers tenant, UUID determination) {
        return TenantContext.runAs(tenant.tenantId(), () -> jdbc.sql("SELECT status FROM determination WHERE id = :id").param("id", determination)
                .query(String.class).single());
    }
}
