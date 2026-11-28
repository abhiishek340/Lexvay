package com.lexvay.program;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** One more target state of a program, by its two-letter code. */
public record AddProgramJurisdictionRequest(@NotNull @Pattern(regexp = "^[A-Z]{2}$") String jurisdiction) {
}
