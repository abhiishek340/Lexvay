package com.lexvay.program;

import java.util.List;
import java.util.UUID;

/** {@code withdrawn} is set when an academic export withdrew the course; it keeps its versions, and assessments leave it out (AC-2b). */
public record Course(UUID id, UUID programId, String code, String title, List<CourseVersion> versions, Withdrawal withdrawn) {
}
