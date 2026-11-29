package com.lexvay.job;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * A queued unit of work. {@code entityId} is the record it works on; {@code payload} is its JSON input; {@code result} is what a
 * successful job of a type that has one reported, and null otherwise.
 */
public record Job(UUID id, UUID tenantId, JobType type, UUID entityId, String payload, JobStatus status, int attempts,
                  OffsetDateTime lockedAt, String error, JobResult result, OffsetDateTime createdAt) {
}
