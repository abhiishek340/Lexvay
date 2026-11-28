package com.lexvay.catalog;

import com.lexvay.program.CreditUnit;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * A person's decision on a proposal. A rejection needs a reason. {@code creditUnit} says what unit the credits of a course
 * the proposal creates are in, as the catalog does not say it; it defaults to SEMESTER, as a course made by hand does.
 */
public record DecisionRequest(@NotNull Proposal.Outcome decision, @Size(max = 500) String reason, CreditUnit creditUnit) {

    public DecisionRequest {
        creditUnit = creditUnit == null ? CreditUnit.SEMESTER : creditUnit;
    }
}
