package com.lexvay.academic;

import com.lexvay.change.WithdrawnRecord;
import com.lexvay.common.ConflictException;
import com.lexvay.common.TenantContext;
import com.lexvay.program.CourseRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Applies a validated manifest, in the transaction of the sync: programs, courses, graduation groups, documents, then
 * withdrawals. Everything goes through the services a person's actions use, so rules, audit and versioning apply (D-597).
 * What a service refuses (a code that is taken, a group that asks for more courses than it has) refuses the export, with
 * the service's own reason, because waiting does not change it.
 */
@Component
class ExportApplier {

    /** What the sync did: its report, and the courses and documents it withdrew, which the sync's signed determinations may cite. */
    record Applied(SyncReport report, List<WithdrawnRecord> withdrawn) {
    }

    private final ExternalRefRepository refs;
    private final CourseRepository courses;
    private final ProgramApplier programs;
    private final CourseApplier courseApplier;
    private final GroupApplier groups;
    private final DocumentApplier documents;
    private final WithdrawalApplier withdrawals;

    ExportApplier(ExternalRefRepository refs, CourseRepository courses, ProgramApplier programs, CourseApplier courseApplier,
                  GroupApplier groups, DocumentApplier documents, WithdrawalApplier withdrawals) {
        this.refs = refs;
        this.courses = courses;
        this.programs = programs;
        this.courseApplier = courseApplier;
        this.groups = groups;
        this.documents = documents;
        this.withdrawals = withdrawals;
    }

    /** {@code syncId} is the id the sync's report is recorded under; every reference the export creates names it (AC-2c). */
    Applied apply(AcademicSource source, ExportManifest manifest, ExportSession export, UUID syncId) {
        SyncRun run = new SyncRun(source, manifest, new SyncRefs(refs, TenantContext.require(), source.id(), syncId), courses);
        try {
            programs.apply(run);
            courseApplier.apply(run);
            groups.apply(run);
            documents.apply(run, export);
            withdrawals.apply(run);
        } catch (IllegalArgumentException | ConflictException refused) {
            throw new ExportRejected(refused.getMessage(), refused);
        }
        if (manifest.mode() == ExportManifest.Mode.FULL) {
            run.unlistedIds().forEach(ref -> run.report().notInLastFull(ref.kind(), ref.externalId()));
        }
        return new Applied(run.report(), run.withdrawnRecords());
    }
}
