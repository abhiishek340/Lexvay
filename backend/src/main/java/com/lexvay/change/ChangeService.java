package com.lexvay.change;

import com.lexvay.assessment.AssessmentService;
import com.lexvay.assessment.MappingRepository;
import com.lexvay.audit.AuditService;
import com.lexvay.auth.CurrentUser;
import com.lexvay.common.ConflictException;
import com.lexvay.common.NotFoundException;
import com.lexvay.common.TenantContext;
import com.lexvay.job.JobRepository;
import com.lexvay.job.JobType;
import com.lexvay.program.Withdrawal;
import com.lexvay.rule.RuleVersionRepository;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Spec section 7. A new rule version or course version creates a change event, reopens the signed
 * determinations that depend on the old version (D-029) and marks the mappings that cite it stale. A pathway group
 * that is added or retired creates one as well and reopens the program's signed determinations (D-667), and so does a
 * course or document an academic export withdrew that a signed determination's evidence cites (D-688), and so does a rule
 * version that is recorded as, or found to be, out of force while a signed determination names it (LAW-7). The re-run is a
 * job; its preconditions are checked here so the caller gets a 409 instead of a failed job.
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
     * program's signed determinations are reopened. Only a group of the program's own catalog year is part of the pathway an
     * assessment evaluates (D-663), and only a program that has been assessed has anything resting on its pathway; for any
     * other group the change is audited by the group's own entries and creates no event (D-667).
     */
    public void onPathwayGroupChanged(UUID programId, UUID groupId, String catalogYear, String label, PathwayChange change) {
        boolean evaluated = jdbc.sql("SELECT EXISTS (SELECT 1 FROM assessment a JOIN program p ON p.id = a.program_id "
                        + "WHERE p.id = :program AND p.catalog_year = :year)")
                .param("program", programId).param("year", catalogYear).query(Boolean.class).single();
        if (!evaluated) {
            return;
        }
        UUID eventId = changes.insertPathway(TenantContext.require(), groupId, change, CurrentUser.idOrNull());
        List<UUID> reopened = jdbc.sql("""
                UPDATE determination SET status = 'REOPENED' WHERE program_id = :program AND status = 'SIGNED' RETURNING id
                """).param("program", programId).query(UUID.class).list();
        String reason = change.reason(label);
        for (UUID determinationId : reopened) {
            audit.record("DETERMINATION_REOPENED", "determination", determinationId, Map.of("changeEventId", eventId.toString(), "reason", reason));
        }
        audit.record("CHANGE_EVENT_CREATED", "change_event", eventId, Map.of("kind", "PATHWAY", "oldId", groupId.toString(),
                "newId", groupId.toString(), "programId", programId.toString(), "change", change.name(),
                "reopenedDeterminations", reopened.size(), "staleMappings", 0));
    }

    /** A signed determination, its program and the institution's id of a withdrawn record its accepted evidence cites. */
    private record Citation(UUID determinationId, UUID programId, String externalId) {
    }

    /**
     * Finds the signed determinations whose accepted evidence cites a withdrawn record and reopens them, in one statement. A
     * determination is the signed rule version of one jurisdiction of an assessment, so its mappings are those of that assessment,
     * jurisdiction and rule version; the latest review event of each says whether it was accepted. A mapping cites a withdrawn
     * document, or a document of a course version of a withdrawn course. The tombstones are this sync's (its source, and the kinds
     * and ids it wrote); each names one row of the institution's record, and {@link Withdrawal#SAME_RECORD} reaches every row of
     * it, so a determination that cites an older version of a document is reopened too (D-692). The reopening is the
     * {@code UPDATE ... RETURNING} the other reopenings here make, and the outer select reports which withdrawn records each
     * reopened determination cited, from the rows it saw before the update.
     */
    private static final String REOPEN_CITING_WITHDRAWN = """
            WITH withdrawn AS (
                SELECT wt.kind, wt.external_id, wr.entity_id
                FROM unnest(CAST(:kinds AS text[]), CAST(:externalIds AS text[])) AS w(kind, external_id)
                JOIN academic_sync sy ON sy.id = :syncId
                JOIN academic_tombstone wt ON wt.source_id = sy.source_id AND wt.kind = w.kind AND wt.external_id = w.external_id
                JOIN external_ref wr""" + " ON " + Withdrawal.SAME_RECORD + """

            ), withdrawn_documents AS (
                SELECT w.external_id, doc.id AS document_id FROM withdrawn w JOIN document doc ON doc.id = w.entity_id WHERE w.kind = 'DOCUMENT'
                UNION ALL
                SELECT w.external_id, doc.id FROM withdrawn w
                JOIN course_version cv ON cv.course_id = w.entity_id
                JOIN document doc ON doc.course_version_id = cv.id
                WHERE w.kind = 'COURSE'
            ), cited AS (
                SELECT d.id AS determination_id, d.program_id, wd.external_id
                FROM withdrawn_documents wd
                JOIN evidence_span es ON es.document_id = wd.document_id
                JOIN mapping m ON m.evidence_span_id = es.id
                JOIN requirement r ON r.id = m.requirement_id
                JOIN determination d ON d.assessment_id = m.assessment_id AND d.jurisdiction_id = m.jurisdiction_id
                                    AND d.rule_version_id = r.rule_version_id
                """ + MappingRepository.LATEST_EVENT + """
                WHERE d.status = 'SIGNED' AND le.kind = 'ACCEPTED'
            ), reopened AS (
                UPDATE determination SET status = 'REOPENED' WHERE id IN (SELECT determination_id FROM cited) RETURNING id
            )
            SELECT c.determination_id, c.program_id, c.external_id FROM cited c JOIN reopened ro ON ro.id = c.determination_id
            ORDER BY c.program_id, c.determination_id, c.external_id
            """;

    /**
     * Called inside the transaction of an academic sync, after it wrote the tombstones of the courses and documents it withdrew
     * and its own row. A signed determination whose accepted evidence cites a withdrawn document, or a document of a withdrawn
     * course, rests on a record the institution has withdrawn, so it is reopened as a course version change reopens it (D-688).
     * One event for the sync and program names the cited records. A program none of whose signed determinations cites one has
     * nothing reopened and no event (D-689); the tombstones are the record that it was withdrawn.
     */
    public void onWithdrawn(UUID syncId, String exportId, List<WithdrawnRecord> withdrawn) {
        if (withdrawn.isEmpty()) {
            return;
        }
        Map<UUID, List<Citation>> byProgram = jdbc.sql(REOPEN_CITING_WITHDRAWN)
                .param("syncId", syncId)
                .param("kinds", withdrawn.stream().map(w -> w.kind().name()).toArray(String[]::new))
                .param("externalIds", withdrawn.stream().map(WithdrawnRecord::externalId).toArray(String[]::new))
                .query((rs, i) -> new Citation(rs.getObject("determination_id", UUID.class), rs.getObject("program_id", UUID.class),
                        rs.getString("external_id")))
                .list().stream().collect(Collectors.groupingBy(Citation::programId, LinkedHashMap::new, Collectors.toList()));
        String reason = "Withdrawn by the academic export " + exportId;
        byProgram.forEach((programId, citations) -> {
            Set<UUID> reopened = new LinkedHashSet<>();
            Set<String> cited = new TreeSet<>();
            citations.forEach(citation -> {
                reopened.add(citation.determinationId());
                cited.add(citation.externalId());
            });
            UUID eventId = changes.insertWithdrawal(TenantContext.require(), programId, exportId, syncId, List.copyOf(cited), CurrentUser.idOrNull());
            for (UUID determinationId : reopened) {
                audit.record("DETERMINATION_REOPENED", "determination", determinationId, Map.of("changeEventId", eventId.toString(), "reason", reason));
            }
            audit.record("CHANGE_EVENT_CREATED", "change_event", eventId, Map.of("kind", "WITHDRAWAL", "oldId", programId.toString(),
                    "newId", programId.toString(), "programId", programId.toString(), "exportId", exportId, "syncId", syncId.toString(),
                    "withdrawnIds", List.copyOf(cited), "reopenedDeterminations", reopened.size(), "staleMappings", 0));
        });
    }

    /** A signed determination that rests on a rule version now out of force, and why that version is. */
    private record OutOfForceCitation(UUID determinationId, UUID ruleVersionId, String label, String cause, LocalDate on, UUID statusRowId) {
    }

    /**
     * Finds the signed determinations whose rule version is out of force on {@code :asOf} and reopens them, in one statement. The
     * condition is {@link RuleVersionRepository#OUT_OF_FORCE}, the negation of what the selection of the rule in force asks (D-556),
     * read from {@code rule_version_current}, so the version's newest status row decides. {@code :ruleVersionId} limits it to one
     * version; null checks them all. The cause is the recorded status when it is not a final one, else EXPIRED (the end date passed),
     * and it applies from the end date when that is not in the future, else from {@code :asOf}. The status row it rests on is the
     * version's newest, null when no correction was ever recorded. The outer select reports each reopened determination from the
     * rows it saw before the update.
     */
    private static final String REOPEN_OUT_OF_FORCE = """
            WITH out_of_force AS (
                SELECT d.id AS determination_id, rv.id AS rule_version_id, rv.label,
                       CASE WHEN %1$s THEN 'EXPIRED' ELSE rv.legal_status END AS cause,
                       LEAST(rv.effective_to, CAST(:asOf AS date)) AS on_date,
                       (SELECT s.id FROM rule_version_status s WHERE s.rule_version_id = rv.id
                        ORDER BY s.recorded_at DESC, s.id DESC LIMIT 1) AS status_row_id
                FROM determination d
                JOIN rule_version_current rv ON rv.id = d.rule_version_id
                WHERE d.status = 'SIGNED' AND (CAST(:ruleVersionId AS uuid) IS NULL OR rv.id = :ruleVersionId) AND %2$s
            ), reopened AS (
                UPDATE determination SET status = 'REOPENED' WHERE id IN (SELECT determination_id FROM out_of_force) RETURNING id
            )
            SELECT o.* FROM out_of_force o JOIN reopened r ON r.id = o.determination_id
            ORDER BY o.rule_version_id, o.determination_id
            """.formatted(RuleVersionRepository.FINAL_STATUS, RuleVersionRepository.OUT_OF_FORCE);

    /**
     * Called inside the transaction that records a status or an end date for a rule version, once that position is out of force on
     * {@code today} ({@link com.lexvay.rule.LegalPosition#outOfForce}). The version's signed determinations are reopened and one
     * event names the status row (LAW-7, D-816). A version no signed determination cites has nothing reopened and no event.
     */
    public void onRuleStatusRecorded(UUID ruleVersionId, LocalDate today) {
        reopenOutOfForce(ruleVersionId, today);
    }

    /**
     * The nightly check of one tenant: every signed determination whose rule version is out of force on {@code today} is reopened,
     * with one event per version. A reopened determination is no longer signed, so a second run finds nothing and makes no event
     * (D-819). Returns how many determinations it reopened.
     */
    public int onRuleExpiryChecked(LocalDate today) {
        return reopenOutOfForce(null, today);
    }

    private int reopenOutOfForce(UUID ruleVersionId, LocalDate today) {
        Map<UUID, List<OutOfForceCitation>> byVersion = jdbc.sql(REOPEN_OUT_OF_FORCE).param("asOf", today).param("ruleVersionId", ruleVersionId)
                .query((rs, i) -> new OutOfForceCitation(rs.getObject("determination_id", UUID.class), rs.getObject("rule_version_id", UUID.class),
                        rs.getString("label"), rs.getString("cause"), rs.getObject("on_date", LocalDate.class),
                        rs.getObject("status_row_id", UUID.class)))
                .list().stream().collect(Collectors.groupingBy(OutOfForceCitation::ruleVersionId, LinkedHashMap::new, Collectors.toList()));
        byVersion.forEach((versionId, citations) -> {
            OutOfForceCitation first = citations.get(0);
            UUID eventId = changes.insertRuleStatus(TenantContext.require(), versionId, first.cause(), first.on(), first.statusRowId(),
                    CurrentUser.idOrNull());
            String reason = "Law cited is no longer in force: " + first.label() + ", " + first.cause() + " on " + first.on();
            for (OutOfForceCitation citation : citations) {
                audit.record("DETERMINATION_REOPENED", "determination", citation.determinationId(),
                        Map.of("changeEventId", eventId.toString(), "reason", reason));
            }
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("kind", "RULE_STATUS");
            detail.put("oldId", versionId.toString());
            detail.put("newId", versionId.toString());
            detail.put("ruleStatus", first.cause());
            detail.put("ruleStatusOn", first.on().toString());
            if (first.statusRowId() != null) {
                detail.put("ruleVersionStatusId", first.statusRowId().toString());
            }
            detail.put("reopenedDeterminations", citations.size());
            detail.put("staleMappings", 0);
            audit.record("CHANGE_EVENT_CREATED", "change_event", eventId, detail);
        });
        return byVersion.values().stream().mapToInt(List::size).sum();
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
        UUID jobId = switch (view.kind()) {
            case PATHWAY, WITHDRAWAL, RULE_STATUS -> assessAgain(view);
            case RULE_VERSION, COURSE_VERSION -> jobs.enqueue(JobType.RERUN_CHANGE, changeEventId, Map.of("changeEventId", changeEventId.toString()));
        };
        audit.record("CHANGE_RERUN_REQUESTED", "change_event", changeEventId, Map.of("kind", view.kind().name(), "jobId", jobId.toString()));
        return new RerunResult(changeEventId, jobId);
    }

    /**
     * A pathway change, a withdrawal or a rule that went out of force is handled by assessing the program again: the new assessment
     * records the pathway in force (D-664), which is what the signing guard compares, reads the withdrawals again, so it cites nothing
     * an export withdrew (AC-2b, D-656, D-657), and selects the rule in force today (D-556), which may be the version that replaced
     * the one that ended, or none (409 "No rule in force", and the event stays open). The assessment's job is the re-run, and the event
     * is closed with the request (D-668, D-691, D-821). A rule version's event belongs to every program whose determination it reopened;
     * each is assessed, and the job returned is the first one's.
     */
    private UUID assessAgain(ChangeEventView view) {
        List<UUID> programs = view.kind() == ChangeKind.RULE_STATUS ? changes.programsOf(view.reopenedDeterminationIds()) : List.of(view.programId());
        List<UUID> jobIds = programs.stream().map(program -> assessments.start(program, null).jobId()).toList();
        changes.markHandled(view.id());
        return jobIds.getFirst();
    }
}
