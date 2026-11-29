package com.lexvay.change;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * A change event with what it affects, for the Changes screen. The program, group label, {@code pathwayChange} and, for
 * COURSE_ADDED, the codes of the courses the new group has over the one it replaced are set for a PATHWAY event only. A
 * WITHDRAWAL event has the program, the export that withdrew and the codes and file names of what it withdrew that the
 * program's signed determinations cited ({@code withdrawnRecords}). A RULE_STATUS event is about one rule version: its jurisdiction and
 * label (as both the old and the new one), the word for why it is out of force ({@code ruleStatus}, V040) and the date that applies from.
 */
public record ChangeEventView(UUID id, ChangeKind kind, UUID oldId, UUID newId, ChangeStatus status, OffsetDateTime createdAt,
                              String jurisdiction, String oldLabel, String newLabel, boolean newApproved,
                              String courseCode, String oldCatalogYear, String newCatalogYear, boolean newVersionHasDocument,
                              UUID programId, String programName, String groupLabel, String addedCourses, PathwayChange pathwayChange,
                              String exportId, String withdrawnRecords, String ruleStatus, LocalDate ruleStatusOn,
                              List<UUID> reopenedDeterminationIds) {
}
