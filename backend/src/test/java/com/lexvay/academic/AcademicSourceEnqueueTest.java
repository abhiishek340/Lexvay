package com.lexvay.academic;

import static org.assertj.core.api.Assertions.assertThat;

import com.lexvay.common.TenantContext;
import com.lexvay.common.TestTenants;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/**
 * Which sources the scheduler queues, through the statement it runs: every tenant, only active and due sources, never a
 * second job while one is queued or running. The scheduler bean itself is off in tests.
 */
class AcademicSourceEnqueueTest extends AbstractAcademicTest {

    @Autowired AcademicSourceRepository repository;
    @Autowired ApplicationContext context;

    private UUID source(TestTenants.TenantWithUsers tenant, String label) {
        return TenantContext.runAs(tenant.tenantId(), () -> {
            UUID id = UUID.randomUUID();
            repository.insert(id, tenant.tenantId(), label, AcademicSourceKind.DROP_FOLDER, null, 60,
                    new AcademicSource.Connection(label, null, null, null, null, null, null), null);
            return id;
        });
    }

    private void dueInMinutes(TestTenants.TenantWithUsers tenant, UUID id, int minutes) {
        TenantContext.runAs(tenant.tenantId(), () -> jdbc.sql("UPDATE academic_source SET next_sync_at = now() + :minutes * interval '1 minute' WHERE id = :id")
                .param("minutes", minutes).param("id", id).update());
    }

    private long jobs(TestTenants.TenantWithUsers tenant, UUID id) {
        return TenantContext.runAs(tenant.tenantId(), () -> jdbc.sql("SELECT count(*) FROM job WHERE type = 'SYNC_ACADEMIC_SOURCE' AND entity_id = :id")
                .param("id", id).query(Long.class).single());
    }

    @Test
    void theSchedulerIsOffUnlessTheOwnerTurnsItOn() {
        assertThat(context.getBeanNamesForType(AcademicSourceScheduler.class)).isEmpty();
    }

    @Test
    void everyTenantsDueActiveSourceIsQueuedExactlyOnce() {
        var other = tenants.create("other");
        UUID fresh = source(t, "fresh");
        UUID overdue = source(t, "overdue");
        dueInMinutes(t, overdue, -6 * 60);
        UUID later = source(t, "later");
        dueInMinutes(t, later, 50);
        UUID paused = source(t, "paused");
        TenantContext.runAs(t.tenantId(), () -> repository.updateOperation(paused, false, 60));
        UUID otherTenants = source(other, "other");

        int queued = repository.enqueueDue();

        assertThat(queued).isGreaterThanOrEqualTo(3);
        assertThat(jobs(t, fresh)).as("a new source is due at once").isEqualTo(1);
        assertThat(jobs(t, overdue)).isEqualTo(1);
        assertThat(jobs(t, later)).as("not due for fifty minutes").isZero();
        assertThat(jobs(t, paused)).as("paused").isZero();
        assertThat(jobs(other, otherTenants)).as("another tenant is served too").isEqualTo(1);
        assertThat(jobs(t, otherTenants)).as("and the job belongs to that tenant only").isZero();
        var job = TenantContext.runAs(other.tenantId(), () -> jdbc.sql("SELECT status, created_by FROM job WHERE entity_id = :id")
                .param("id", otherTenants).query().singleRow());
        assertThat(job).containsEntry("status", "QUEUED").containsEntry("created_by", null);

        repository.enqueueDue();
        assertThat(jobs(t, fresh)).as("no second job while one is queued").isEqualTo(1);
    }

    @Test
    void aSourceIsDueAgainOnlyOnceItsSyncHasRunAndItsScheduleHasPassed() {
        UUID id = source(t, "cycle");
        repository.enqueueDue();
        assertThat(jobs(t, id)).isEqualTo(1);

        runner.runPending();
        repository.enqueueDue();
        assertThat(jobs(t, id)).as("the sync ran (and found no manifest); the next one is an hour away").isEqualTo(1);

        dueInMinutes(t, id, -1);
        repository.enqueueDue();
        assertThat(jobs(t, id)).isEqualTo(2);
    }
}
