package com.lexvay.academic;

import com.lexvay.audit.AuditService;
import com.lexvay.auth.CurrentUser;
import com.lexvay.common.ConflictException;
import com.lexvay.common.NotFoundException;
import com.lexvay.common.TenantContext;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Registers and runs the exports a tenant receives (AC-2). Only an administrator changes anything here, and each change is audited. */
@Service
public class AcademicSourceService {

    public record SyncQueued(UUID jobId) {
    }

    private static final int DEFAULT_SFTP_PORT = 22;

    private final AcademicSourceRepository sources;
    private final AcademicSyncRepository syncs;
    private final AcademicProperties properties;
    private final AuditService audit;

    public AcademicSourceService(AcademicSourceRepository sources, AcademicSyncRepository syncs, AcademicProperties properties,
                                 AuditService audit) {
        this.sources = sources;
        this.syncs = syncs;
        this.properties = properties;
        this.audit = audit;
    }

    @Transactional
    public AcademicSource create(CreateAcademicSourceRequest request) {
        AcademicSource.Connection connection = connection(request);
        List<String> scope = scope(request.programScope());
        UUID id = UUID.randomUUID();
        String label = request.label().trim();
        sources.insert(id, TenantContext.require(), label, request.kind(), scope, request.scheduleMinutes(), connection,
                CurrentUser.idOrNull());
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("label", label);
        detail.put("kind", request.kind().name());
        detail.put("scheduleMinutes", request.scheduleMinutes());
        if (scope != null) {
            detail.put("programScope", scope);
        }
        if (connection.dropPath() != null) {
            detail.put("dropPath", connection.dropPath());
        } else {
            detail.put("host", connection.host());
            detail.put("port", connection.port());
            detail.put("user", connection.user());
            detail.put("remoteDirectory", connection.remoteDirectory());
            detail.put("hostKeyFingerprint", connection.hostKeyFingerprint());
            detail.put("privateKeyEnv", connection.privateKeyEnv());
        }
        audit.record("ACADEMIC_SOURCE_CREATED", "academic_source", id, detail);
        return sources.findById(id).orElseThrow();
    }

    /** Pauses or resumes a source and sets how often it runs. Where it reads from does not change (D-598). */
    @Transactional
    public AcademicSource update(UUID id, UpdateAcademicSourceRequest request) {
        AcademicSource before = find(id);
        sources.updateOperation(id, request.active(), request.scheduleMinutes());
        audit.record("ACADEMIC_SOURCE_CHANGED", "academic_source", id, Map.of(
                "active", request.active(), "previousActive", before.active(),
                "scheduleMinutes", request.scheduleMinutes(), "previousScheduleMinutes", before.scheduleMinutes()));
        return sources.findById(id).orElseThrow();
    }

    @Transactional(readOnly = true)
    public List<AcademicSource> list() {
        return sources.list();
    }

    @Transactional(readOnly = true)
    public List<AcademicSync> syncs(UUID id, int limit) {
        find(id);
        return syncs.latest(id, limit);
    }

    /** An administrator asks for a sync now, whether or not the source is due or active. */
    @Transactional
    public SyncQueued syncNow(UUID id) {
        find(id);
        UUID jobId = sources.enqueueSync(id, CurrentUser.idOrNull())
                .orElseThrow(() -> new ConflictException("A sync of this source is already queued or running"));
        audit.record("ACADEMIC_SYNC_REQUESTED", "academic_source", id, Map.of("jobId", jobId.toString()));
        return new SyncQueued(jobId);
    }

    private AcademicSource find(UUID id) {
        return sources.findById(id).orElseThrow(() -> new NotFoundException("Academic source not found"));
    }

    /** The settings of the kind the request names, and none of the other kind. */
    private AcademicSource.Connection connection(CreateAcademicSourceRequest request) {
        boolean hasSftp = request.host() != null || request.port() != null || request.user() != null
                || request.remoteDirectory() != null || request.hostKeyFingerprint() != null || request.privateKeyEnv() != null;
        if (request.kind() == AcademicSourceKind.DROP_FOLDER) {
            if (hasSftp) {
                throw new IllegalArgumentException("A drop folder takes no SFTP settings");
            }
            if (request.dropPath() == null) {
                throw new IllegalArgumentException("A drop folder needs dropPath");
            }
            if (!properties.hasDropRoot()) {
                throw new IllegalArgumentException("No drop root is configured on this server, so a drop folder cannot be added");
            }
            requirePath(() -> ExportPaths.segments(request.dropPath()));
            return new AcademicSource.Connection(request.dropPath(), null, null, null, null, null, null);
        }
        if (request.dropPath() != null) {
            throw new IllegalArgumentException("An SFTP source takes no dropPath");
        }
        List<String> missing = new ArrayList<>();
        require(request.host(), "host", missing);
        require(request.user(), "user", missing);
        require(request.remoteDirectory(), "remoteDirectory", missing);
        require(request.hostKeyFingerprint(), "hostKeyFingerprint", missing);
        require(request.privateKeyEnv(), "privateKeyEnv", missing);
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException("An SFTP source needs " + String.join(", ", missing));
        }
        requirePath(() -> ExportPaths.segments(request.remoteDirectory().substring(1)));
        return new AcademicSource.Connection(null, request.host(), request.port() == null ? DEFAULT_SFTP_PORT : request.port(),
                request.user(), request.remoteDirectory(), request.hostKeyFingerprint(), request.privateKeyEnv());
    }

    private static void require(String value, String name, List<String> missing) {
        if (value == null) {
            missing.add(name);
        }
    }

    private static void requirePath(Runnable check) {
        try {
            check.run();
        } catch (ExportRejected e) {
            throw new IllegalArgumentException(e.getMessage(), e);
        }
    }

    /** The ids without repeats, or null for every program. */
    private static List<String> scope(List<String> programScope) {
        return programScope == null || programScope.isEmpty() ? null : List.copyOf(new LinkedHashSet<>(programScope));
    }
}
