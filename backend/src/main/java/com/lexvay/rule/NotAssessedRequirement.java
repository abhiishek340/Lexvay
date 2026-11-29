package com.lexvay.rule;

/**
 * A requirement of a rule version that a determination does not assess (LAW-3), listed beside it with the scope in words and the
 * citation a person gave for it, so that nobody reads the determination as covering it. {@code jurisdiction} is the state's code.
 */
public record NotAssessedRequirement(String jurisdiction, String ref, String title, String text, RequirementScope scope,
                                     String scopeLabel, String scopeBasis) {

    public static NotAssessedRequirement of(String jurisdiction, Requirement requirement) {
        return new NotAssessedRequirement(jurisdiction, requirement.ref(), requirement.title(), requirement.text(), requirement.scope(),
                requirement.scope().label(), requirement.scopeBasis());
    }
}
