package com.lexvay.program;

import java.util.List;
import java.util.UUID;

/**
 * {@code withdrawn} is set when an academic export withdrew the course; it keeps its versions, and assessments leave it out
 * (AC-2b). {@code origin} is set when an export created it (AC-2c).
 */
public record Course(UUID id, UUID programId, String code, String title, List<CourseVersion> versions, Withdrawal withdrawn, Origin origin) {
}
