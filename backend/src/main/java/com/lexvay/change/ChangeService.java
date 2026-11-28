package com.lexvay.change;

import com.lexvay.assessment.AssessmentService;
import com.lexvay.audit.AuditService;
import com.lexvay.auth.CurrentUser;
import com.lexvay.assessment.MappingRepository;
import com.lexvay.common.ConflictException;
import com.lexvay.common.NotFoundException;
import com.lexvay.common.TenantContext;
import com.lexvay.job.JobRepository;
import com.lexvay.job.JobType;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Spec section 7. A new rule version or course version creates a change event, reopens the signed
 * determinations that depend on the old version (D-029) and marks the mappings that cite it stale. A pathway group
 * that is added or retired creates one as well and reopens the program's signed determinations (D-667). The
 * re-run is a job; its preconditions are checked here so the caller gets a 409 instead of a failed job.
 */
@Service
public class ChangeService {

    public record RerunResult(UUID changeEventId, UUID jobId) {
    }

    private final ChangeEventRepository changes;
    private final MappingRepository mappings;
    private final AssessmentService assessments;
    private final JobRepository jobs;
    private final AuditService audit;
    private final JdbcClient jdbc;

    public ChangeService(ChangeEventRepository changes, MappingRepository mappings, AssessmentService assessments, JobRepository jobs,
                         AuditService audit, JdbcClient jdbc) {
        this.changes = changes;
        this.mappings = mappings;
        this.assessments = assessments;
        this.jobs = jobs;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    /**
     * Called inside the transaction that creates the superseding rule version. That version comes from a person or
     * from a rule source check; a check has no signed-in user, so the event is then created by the system (null).
     */
    public UUID onRuleVersionSuperseded(UUID oldRuleVersionId, UUID newRuleVersionId, String newLabel) {
        UUID actor = CurrentUser.idOrNull();
        UUID eventId = changes.insert(TenantContext.require(), ChangeKind.RULE_VERSION, oldRuleVersionId, newRuleVersionId, actor);
        List<UUID> reopened = jdbc.sql("UPDATE determination SET status = 'REOPENED' WHERE rule_version_id = :old AND status = 'SIGNED' RETURNING id")
                .param("old", oldRuleVersionId).query(UUID.class).list();
        for (UUID determinationId : reopened) {
            audit.record("DETERMINATION_REOPENED", "determination", determinationId, Map.of("changeEventId", eventId.toString(), "reason", "New rule version: " + newLabel));
        }
        int stale = mappings.markStaleByRuleVersion(oldRuleVersionId);
        audit.record("CHANGE_EVENT_CREATED", "change_event", eventId, Map.of("kind", "RULE_VERSION", "oldId", oldRuleVersionId.toString(),
                "newId", newRuleVersionId.toString(), "reopenedDeterminations", reopened.size(), "staleMappings", stale));
        return eventId;
    }

    /** Called inside the transaction that creates the new course version, by a person or by an export sync (no user). */
    public UUID onCourseVersionAdded(UUID oldCourseVersionId, UUID newCourseVersionId, String courseCode) {
        UUID actor = CurrentUser.idOrNull();
        UUID eventId = changes.insert(TenantContext.require(), ChangeKind.COURSE_VERSION, oldCourseVersionId, newCourseVersionId, actor);
        List<UUID> reopened = jdbc.sql("""
                UPDATE determination d SET status = 'REOPENED' WHERE d.status = 'SIGNED'
                  AND EXISTS (SELECT 1 FROM determination_course_version dcv WHERE dcv.determination_id = d.id AND dcv.course_version_id = :old)
                RETURNING d.id
                """).param("old", oldCourseVersionId).query(UUID.class).list();
        for (UUID determinationId : reopened) {
            audit.record("DETERMINATION_REOPENED", "determination", determinationId, Map.of("changeEventId", eventId.toString(), "reason", "New course version: " + courseCode));
        }
        int stale = mappings.markStaleByCourseVersion(oldCourseVersionId);
        audit.record("CHANGE_EVENT_CREATED", "change_event", eventId, Map.of("kind", "COURSE_VERSION", "oldId", oldCourseVersionId.toString(),
                "newId", newCourseVersionId.toString(), "reopenedDeterminations", reopened.size(), "staleMappings", stale));
        return eventId;
    }

    /**
     * Called inside the transaction that adds or retires a pathway group, by a person or by an export sync (no user). The
     * program's signed determinations are reopened when the group is of its own catalog year, the pathway an assessment
     * evaluates (D-667); a group of another year is recorded and reopens nothing. A program that has never been assessed has
     * nothing that rests on its pathway, so setting the pathway up creates no event.
     */
    public void onPathwayGroupChanged(UUID programId, UUID groupId, String catalogYear, String label, PathwayChange change) {
        boolean assessed = jdbc.sql("SELECT EXISTS (SELECT 1 FROM assessment WHERE program_id = :program)")
                .param("program", programId).query(Boolean.class).single();
        if (!assessed) {
            return;
        }
        UUID eventId = changes.insertPathway(TenantContext.require(), groupId, change, CurrentUser.idOrNull());
        List<UUID> reopened = jdbc.sql("""
                UPDATE determination d SET status = 'REOPENED' FROM program p
                WHERE p.id = d.program_id AND d.program_id = :program AND d.status = 'SIGNED' AND p.catalog_year = :year
                RETURNING d.id
                """).param("program", programId).param("year", catalogYear).query(UUID.class).list();
        String reason = "Pathway group " + change.name().toLowerCase() + ": " + label;
        for (UUID determinationId : reopened) {
            audit.record("DETERMINATION_REOPENED", "determination", determinationId, Map.of("changeEventId", eventId.toString(), "reason", reason));
        }
        audit.record("CHANGE_EVENT_CREATED", "change_event", eventId, Map.of("kind", "PATHWAY", "oldId", groupId.toString(),
                "newId", groupId.toString(), "programId", programId.toString(), "change", change.name(),
                "reopenedDeterminations", reopened.size(), "staleMappings", 0));
    }

    @Transactional(readOnly = true)
    public List<ChangeEventView> list() {
        return changes.findViews();
    }

    @Transactional
    public RerunResult rerun(UUID changeEventId) {
        ChangeEventView view = changes.findViewById(changeEventId).orElseThrow(() -> new NotFoundException("Change event not found"));
        if (view.status() == ChangeStatus.HANDLED) {
            throw new ConflictException("This change has already been re-run");
        }
        if (view.kind() == ChangeKind.RULE_VERSION && !view.newApproved()) {
            throw new ConflictException("Approve the new rule version's requirement list before re-running");
        }
        if (view.kind() == ChangeKind.COURSE_VERSION && !view.newVersionHasDocument()) {
            throw new ConflictException("Upload a document for the new course version before re-running");
        }
        UUID jobId = view.kind() == ChangeKind.PATHWAY ? assessPathwayAgain(view)
                : jobs.enqueue(JobType.RERUN_CHANGE, changeEventId, Map.of("changeEventId", changeEventId.toString()));
        audit.record("CHANGE_RERUN_REQUESTED", "change_event", changeEventId, Map.of("kind", view.kind().name(), "jobId", jobId.toString()));
        return new RerunResult(changeEventId, jobId);
    }

    /**
     * A pathway change is handled by assessing the program again: the new assessment records the pathway in force (D-664),
     * which is what the signing guard compares. The assessment's job is the re-run, and the event is closed with the request.
     */
    private UUID assessPathwayAgain(ChangeEventView view) {
        UUID jobId = assessments.start(view.programId(), null).jobId();
        changes.markHandled(view.id());
        return jobId;
    }
}
