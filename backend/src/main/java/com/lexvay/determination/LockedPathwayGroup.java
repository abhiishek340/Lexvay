package com.lexvay.determination;

import com.lexvay.pathway.GroupKind;
import java.math.BigDecimal;
import java.util.UUID;

/** A pathway group a determination is locked to (product rule 6, D-664), as the report and the evidence package list it. */
public record LockedPathwayGroup(UUID id, String catalogYear, String label, GroupKind kind, Integer minCount, BigDecimal minCredits) {

    /** The kind in words: "all of", "choose count" or "choose credits". */
    public String kindLabel() {
        return kind.name().toLowerCase().replace('_', ' ');
    }

    /** What a choice asks for: "2 courses", "9 credits", or "not recorded" when nobody recorded it; null for ALL_OF, which asks for every course. */
    public String minimum() {
        return switch (kind) {
            case ALL_OF -> null;
            case CHOOSE_COUNT -> minCount == null ? "not recorded" : minCount + (minCount == 1 ? " course" : " courses");
            case CHOOSE_CREDITS -> minCredits == null ? "not recorded" : minCredits.stripTrailingZeros().toPlainString() + " credits";
        };
    }

    /** One line for the report: "Electives, choose count, minimum 2 courses". */
    public String describe() {
        return label + ", " + kindLabel() + (kind == GroupKind.ALL_OF ? "" : ", minimum " + minimum());
    }
}
