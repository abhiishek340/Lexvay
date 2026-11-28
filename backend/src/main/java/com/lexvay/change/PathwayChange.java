package com.lexvay.change;

/**
 * What happened to a pathway. Groups are created and retired, never edited (D-586), and their members are fixed when they
 * are made (D-669): a course joining a group is a replacement group, COURSE_ADDED, one event for the retirement and the
 * creation together.
 */
public enum PathwayChange {
    ADDED, RETIRED, COURSE_ADDED;

    /** The reason a determination is reopened with. */
    String reason(String label) {
        return switch (this) {
            case ADDED -> "Pathway group added: " + label;
            case RETIRED -> "Pathway group retired: " + label;
            case COURSE_ADDED -> "A course was added to pathway group " + label;
        };
    }
}
