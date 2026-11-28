package com.lexvay.catalog;

import java.util.List;
import java.util.UUID;

/**
 * What the program's stored documents and accepted facts do not yet supply for the approved requirements of its target
 * states (AC-3, D-612). It lists gaps in evidence, not findings about the program: it states no verdict and is computed
 * on every read, never stored. {@code rules} are the rule versions read; {@code jurisdictionsWithoutRule} are the target states
 * that have no approved rule in force, for which the list says nothing.
 */
public record EvidenceManifest(UUID programId, String catalogYear, List<RuleRef> rules, List<String> jurisdictionsWithoutRule,
                               List<Entry> entries) {

    public enum Kind {
        CATALOG_YEAR, PROGRAM_TOTAL_CREDITS, PRACTICUM_HOURS, INTERNSHIP_HOURS, SUPERVISION_POLICY, COURSE_DESCRIPTION,
        COURSE_CREDITS, GROUP_MINIMUM
    }

    public record RuleRef(String jurisdiction, String label) {
    }

    /** A requirement the entry leaves without evidence. */
    public record RequirementRef(String jurisdiction, String ref, String title) {
    }

    /** {@code subject} names the course or group the entry is about; null when it is about the program. */
    public record Entry(Kind kind, String subject, String reason, List<RequirementRef> requirements) {
    }
}
