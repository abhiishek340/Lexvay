package com.lexvay.academic;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

/**
 * The report of one sync that applied an export ({@code COMPLETED}) or gave up on it ({@code FAILED}, with the reason).
 * {@code report} holds counts, ids and warnings, never document text.
 */
public record AcademicSync(UUID id, UUID jobId, Status status, String exportId, String mode, OffsetDateTime generatedAt,
                           OffsetDateTime startedAt, OffsetDateTime finishedAt, String error, Map<String, Object> report) {

    public enum Status {
        COMPLETED, FAILED
    }
}
