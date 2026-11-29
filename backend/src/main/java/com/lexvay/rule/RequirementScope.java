package com.lexvay.rule;

/**
 * What kind of condition a requirement of a rule is (LAW-3). A state's rule mixes what a degree program teaches with
 * conditions that come after the degree or attach to the applicant; a program's documents can only ever show the first.
 * Only {@link #PROGRAM_EDUCATION} is assessed: it is mapped, shown on coverage and counted by the signing gate. The others are
 * listed beside the determination as not assessed, in the words of {@link #label()}, with the citation that placed them.
 */
public enum RequirementScope {
    PROGRAM_EDUCATION("Program education"),
    APPLICANT_CONDITION("Applicant condition"),
    POST_DEGREE("After the degree"),
    OUTSIDE_EVIDENCE_SCOPE("Outside what evidence can show");

    private final String label;

    RequirementScope(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
