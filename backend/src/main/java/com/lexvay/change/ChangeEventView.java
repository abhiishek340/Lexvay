package com.lexvay.change;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * A change event with what it affects, for the Changes screen. The program, group label, {@code pathwayChange} and, for
 * COURSE_ADDED, the codes of the courses the new group has over the one it replaced are set for a PATHWAY event only.
 */
public record ChangeEventView(UUID id, ChangeKind kind, UUID oldId, UUID newId, ChangeStatus status, OffsetDateTime createdAt,
                              String jurisdiction, String oldLabel, String newLabel, boolean newApproved,
                              String courseCode, String oldCatalogYear, String newCatalogYear, boolean newVersionHasDocument,
                              UUID programId, String programName, String groupLabel, String addedCourses, PathwayChange pathwayChange,
                              List<UUID> reopenedDeterminationIds) {
}
