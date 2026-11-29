package com.lexvay.rule;

import java.time.LocalDate;

/**
 * The legal status and dates of a rule version, with the citation that supports the dates. A date without a basis
 * is refused, and a rule cannot end before it begins: the same two rules the database enforces (V025).
 */
public record LegalPosition(LegalStatus status, LocalDate effectiveFrom, LocalDate effectiveTo, LocalDate publishedAt,
                            LocalDate adoptedAt, String datesBasis) {

    public LegalPosition {
        if (status == null) {
            throw new IllegalArgumentException("A legal status is required");
        }
        datesBasis = datesBasis == null || datesBasis.isBlank() ? null : datesBasis.trim();
        if (datesBasis == null && (effectiveFrom != null || effectiveTo != null || publishedAt != null || adoptedAt != null)) {
            throw new IllegalArgumentException("Say where the dates come from: a date needs its basis");
        }
        if (effectiveFrom != null && effectiveTo != null && !effectiveTo.isAfter(effectiveFrom)) {
            throw new IllegalArgumentException("The end date must be after the effective date");
        }
    }

    /**
     * Whether a version in this position is out of force on {@code day}: its status is not a final one, or its end date is that
     * day or earlier (the end is exclusive, as in the selection of D-556). {@link RuleVersionRepository#OUT_OF_FORCE} is the same
     * rule for the database; a test holds the two together.
     */
    public boolean outOfForce(LocalDate day) {
        return !status.approvable() || (effectiveTo != null && !effectiveTo.isAfter(day));
    }

    /** What is known of a text that was only observed: no law is attached to it yet. */
    public static LegalPosition unknown() {
        return new LegalPosition(LegalStatus.UNKNOWN, null, null, null, null, null);
    }
}
