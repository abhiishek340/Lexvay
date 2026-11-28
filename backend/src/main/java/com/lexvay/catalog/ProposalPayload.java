package com.lexvay.catalog;

import com.lexvay.pathway.GroupKind;
import java.math.BigDecimal;
import java.util.List;

/** What a proposal says, as stored in {@code academic_proposal.payload}. Every number is one the page states. */
public sealed interface ProposalPayload {

    record TotalCredits(BigDecimal credits) implements ProposalPayload {
    }

    /** {@code credits} may be a range; a course row without a credits cell is not proposed. */
    record RequiredCourse(String code, String title, Quantity credits) implements ProposalPayload {
    }

    /** A member's {@code credits} is null when the page lists the course without them. */
    record Member(String code, String title, Quantity credits) {
    }

    /** {@code rule} is CHOOSE_COUNT with {@code minCount}, or CHOOSE_CREDITS with {@code minCredits}. */
    record ChoiceGroup(String label, GroupKind rule, Integer minCount, BigDecimal minCredits, List<Member> members)
            implements ProposalPayload {
    }

    /** The hours of a practicum or of an internship, as the kind of the proposal says. */
    record Hours(BigDecimal hours) implements ProposalPayload {
    }

    record CourseDescription(String code, String text) implements ProposalPayload {
    }
}
