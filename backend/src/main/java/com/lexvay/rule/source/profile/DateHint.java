package com.lexvay.rule.source.profile;

import java.time.LocalDate;

/**
 * A date the source's own words state, with the words. {@code quote} is the exact text of the page it was read from,
 * and {@code startOffset} and {@code endOffset} locate that quote in the text of the stored document (its pages joined
 * by a newline, D-041). A hint is a proposal for a person to accept; it is never a legal date (D-578).
 */
public record DateHint(HintKind kind, LocalDate date, String quote, int startOffset, int endOffset) {
}
