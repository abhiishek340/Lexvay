package com.lexvay.job;

import com.fasterxml.jackson.annotation.JsonTypeName;

/** What one reading of a catalog document stored: proposals stored, and candidates dropped because their quote was not on the page. */
@JsonTypeName("PROPOSE_ACADEMIC_FACTS")
public record ProposeFactsResult(int proposed, int dropped) implements JobResult {
}
