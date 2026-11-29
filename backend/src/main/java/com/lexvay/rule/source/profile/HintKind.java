package com.lexvay.rule.source.profile;

/**
 * What a date on a source's page says about the text: when it takes effect, was published or adopted, or was repealed.
 * {@code ANTICIPATED_EFFECTIVE} is the day an agency says a proposed rule may take effect: its own form says that day is not
 * the effective date, so it is never offered as one (LAW-1, D-800).
 */
public enum HintKind {
    EFFECTIVE, ANTICIPATED_EFFECTIVE, PUBLISHED, ADOPTED, REPEALED;

    /** What a person is told this date is. */
    public String label() {
        return switch (this) {
            case EFFECTIVE -> "Effective date";
            case ANTICIPATED_EFFECTIVE -> "Agency's anticipated date (not an effective date)";
            case PUBLISHED -> "Publication date";
            case ADOPTED -> "Adoption date";
            case REPEALED -> "Repeal date";
        };
    }

    /** Whether a person may record this date as a legal date of the rule: only the agency's anticipated day is not one. */
    public boolean isLegalDate() {
        return this != ANTICIPATED_EFFECTIVE;
    }
}
