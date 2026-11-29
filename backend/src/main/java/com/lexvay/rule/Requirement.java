package com.lexvay.rule;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * A stored requirement; {@code ordinal} is its position in the rule version's list, from 1, and {@code searchTerms} the
 * vocabulary retrieval searches besides the requirement's own words (F7c). {@code scope} and {@code scopeBasis} (the citation
 * that places it there) are null only in a list nobody has approved yet; an approved list has both on every requirement (LAW-3).
 */
public record Requirement(UUID id, UUID ruleVersionId, String ref, String title, String text, RequirementType type,
                          NumericField numericField, String numericOperator, BigDecimal numericValue,
                          int ordinal, List<String> searchTerms, RequirementScope scope, String scopeBasis) {

    /**
     * Whether the requirement is assessed: mapped to evidence, shown on coverage, counted by the signing gate and the work queue,
     * and checked by the evidence manifest. The one definition of that; everything that decides it asks here.
     */
    public boolean assessed() {
        return scope == RequirementScope.PROGRAM_EDUCATION;
    }
}
