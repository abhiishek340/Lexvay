package com.lexvay.academic;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * A configured export, as listed. The connection holds what is needed to reach the export and nothing secret: an SFTP
 * source names the environment variable that points at its key file. {@code programScope} is null when every program of
 * the export is accepted. The checkpoint is the last export applied completely and is null before the first one.
 */
public record AcademicSource(UUID id, String label, AcademicSourceKind kind, List<String> programScope, int scheduleMinutes,
                              boolean active, Connection connection, Health health, Checkpoint checkpoint,
                              OffsetDateTime nextSyncAt, OffsetDateTime createdAt) {

    /** A drop folder sets {@code dropPath}; an SFTP source sets the rest. */
    public record Connection(String dropPath, String host, Integer port, String user, String remoteDirectory,
                             String hostKeyFingerprint, String privateKeyEnv) {
    }

    /** The facts of the last attempts, and the {@code status} computed from them when the source is read (AC-2c). */
    public record Health(OffsetDateTime lastAttemptAt, OffsetDateTime lastSuccessAt, String lastError, int consecutiveFailures,
                         AcademicSourceHealth status) {
    }

    public record Checkpoint(String exportId, OffsetDateTime generatedAt) {
    }

    public boolean inScope(String programExternalId) {
        return programScope == null || programScope.contains(programExternalId);
    }
}
