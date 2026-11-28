package com.lexvay.academic;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/** How a source is run. Where it reads from never changes: a different location is a different source (D-598). */
public record UpdateAcademicSourceRequest(@NotNull Boolean active, @NotNull @Min(15) @Max(10080) Integer scheduleMinutes) {
}
