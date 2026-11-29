package com.lexvay.academic;

import com.lexvay.audit.AuditService;
import com.lexvay.change.ChangeService;
import com.lexvay.common.TenantContext;
import com.lexvay.job.Job;
import com.lexvay.job.JobHandler;
import com.lexvay.job.JobRepository;
import com.lexvay.job.JobResult;
import com.lexvay.job.JobType;
import com.lexvay.job.PermanentJobFailure;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Reads one source's export and applies it (AC-2). The whole sync is one transaction, the job's: an export is applied
 * entirely or not at all, and the checkpoint moves in the same transaction as the last write (D-603). A sync that fails for
 * good leaves everything where it was, and {@link #onFailed} records the failure in a transaction of its own, so the health
 * of the source shows it and the next scheduled sync tries again. An export that is already the checkpoint is not applied
 * again; that sync records nothing but its own success. The signed determinations that cite a course or document the export
 * withdrew are reopened in the same transaction, once the sync's own row exists for the change event to name (AC-2d).
 * Audit entries name ids and counts, never document text.
 */
@Component
public class SyncAcademicSourceHandler implements JobHandler {

    static final String MANIFEST = "manifest.json";
    static final long MAX_MANIFEST_BYTES = 10L * 1024 * 1024;
    private static final int MAX_ERROR_CHARS = 2000;

    private final AcademicSourceRepository sources;
    private final AcademicSyncRepository syncs;
    private final JobRepository jobs;
    private final Map<AcademicSourceKind, ExportConnector> connectors;
    private final ManifestParser parser;
    private final ExportApplier applier;
    private final AuditService audit;
    private final ChangeService changes;

    SyncAcademicSourceHandler(AcademicSourceRepository sources, AcademicSyncRepository syncs, JobRepository jobs,
                              List<ExportConnector> connectors, ManifestParser parser, ExportApplier applier, AuditService audit,
                              ChangeService changes) {
        this.sources = sources;
        this.syncs = syncs;
        this.jobs = jobs;
        this.connectors = connectors.stream().collect(Collectors.toMap(ExportConnector::kind, Function.identity()));
        this.parser = parser;
        this.applier = applier;
        this.audit = audit;
        this.changes = changes;
    }

    @Override
    public JobType type() {
        return JobType.SYNC_ACADEMIC_SOURCE;
    }

    @Override
    public Optional<JobResult> handle(Job job, Map<String, Object> payload) {
        AcademicSource source = sources.findById(job.entityId())
                .orElseThrow(() -> new PermanentJobFailure("Academic source " + job.entityId() + " not found"));
        try (ExportSession export = connectors.get(source.kind()).open(source)) {
            ExportManifest manifest = parser.parse(export.read(MANIFEST, MAX_MANIFEST_BYTES));
            requireOwnManifest(source, manifest);
            if (source.checkpoint() != null && source.checkpoint().exportId().equals(manifest.exportId())) {
                sources.recordSuccess(source.id(), null);
                return Optional.empty();
            }
            requireNotOlderThanCheckpoint(source, manifest);
            UUID syncId = UUID.randomUUID();
            ExportApplier.Applied applied = applier.apply(source, manifest, export, syncId);
            SyncReport report = applied.report();
            syncs.insert(syncId, TenantContext.require(), source.id(), job.id(), AcademicSync.Status.COMPLETED, manifest.exportId(),
                    manifest.mode().name(), manifest.generatedAt(), started(job), null, report.toMap());
            changes.onWithdrawn(syncId, manifest.exportId(), applied.withdrawn());
            sources.recordSuccess(source.id(), new AcademicSource.Checkpoint(manifest.exportId(), manifest.generatedAt()));
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("syncId", syncId.toString());
            detail.put("jobId", job.id().toString());
            detail.put("exportId", manifest.exportId());
            detail.put("mode", manifest.mode().name());
            detail.put("counts", report.counts());
            audit.recordAs(null, "ACADEMIC_SYNC_COMPLETED", "academic_source", source.id(), detail);
        }
        return Optional.empty();
    }

    @Override
    public void onFailed(Job job) {
        String error = truncated(jobs.findById(job.id()).map(Job::error).orElse("The sync failed"));
        syncs.insert(UUID.randomUUID(), TenantContext.require(), job.entityId(), job.id(), AcademicSync.Status.FAILED, null, null, null, started(job), error, Map.of());
        sources.recordFailure(job.entityId(), error);
        audit.recordAs(null, "ACADEMIC_SYNC_FAILED", "academic_source", job.entityId(), Map.of("jobId", job.id().toString(), "reason", error));
    }

    /** A manifest names the source it is for, so an export dropped into the wrong folder is not applied to another source. */
    private static void requireOwnManifest(AcademicSource source, ExportManifest manifest) {
        if (!source.id().toString().equals(manifest.sourceId())) {
            throw new ExportRejected("The manifest is for the source " + manifest.sourceId() + ", not for this one (" + source.id() + ")");
        }
    }

    /** An older export put back in the folder must not undo a newer one. */
    private static void requireNotOlderThanCheckpoint(AcademicSource source, ExportManifest manifest) {
        if (source.checkpoint() != null && manifest.generatedAt().isBefore(source.checkpoint().generatedAt())) {
            throw new ExportRejected("The export " + ExportPaths.printable(manifest.exportId()) + " was generated before the last export applied ("
                    + ExportPaths.printable(source.checkpoint().exportId()) + ") and is not applied");
        }
    }

    private static OffsetDateTime started(Job job) {
        return job.lockedAt() != null ? job.lockedAt() : OffsetDateTime.now();
    }

    private static String truncated(String text) {
        return text.length() <= MAX_ERROR_CHARS ? text : text.substring(0, MAX_ERROR_CHARS);
    }
}
