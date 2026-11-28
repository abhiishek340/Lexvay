package com.lexvay.academic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The scheduler running for real, as it does when {@code LEXVAY_ACADEMIC_ENABLED} is true. The context is closed afterwards
 * so that no other test class has a scheduler queueing jobs behind its back.
 */
@TestPropertySource(properties = {"lexvay.academic.enabled=true", "lexvay.academic.poll-interval-ms=100"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AcademicSourceSchedulerLoopTest extends AbstractAcademicTest {

    @Autowired AcademicSourceService service;
    @Autowired ApplicationContext context;
    @Autowired TransactionTemplate transaction;

    private long queuedJobs(UUID id) {
        return inTenant(() -> jdbc.sql("SELECT count(*) FROM job WHERE type = 'SYNC_ACADEMIC_SOURCE' AND entity_id = :id")
                .param("id", id).query(Long.class).single());
    }

    private CreateAcademicSourceRequest request(String label) {
        return new CreateAcademicSourceRequest(label, AcademicSourceKind.DROP_FOLDER, null, 60, newFolder().getFileName().toString(),
                null, null, null, null, null, null);
    }

    @Test
    void theSchedulerQueuesADueSourceOnceAndLeavesAPausedOneAlone() throws InterruptedException {
        assertThat(context.getBeanNamesForType(AcademicSourceScheduler.class)).hasSize(1);
        UUID due = inTenant(() -> service.create(request("due")).id());
        // One transaction: the running scheduler must never see the source while it is still active.
        UUID paused = inTenant(() -> transaction.execute(status -> {
            UUID id = service.create(request("paused")).id();
            service.update(id, new UpdateAcademicSourceRequest(false, 60));
            return id;
        }));

        await().atMost(Duration.ofSeconds(10)).until(() -> queuedJobs(due) == 1);
        Thread.sleep(600);

        assertThat(queuedJobs(due)).as("several polls later it is still one job").isEqualTo(1);
        assertThat(queuedJobs(paused)).isZero();
    }
}
