package com.lexvay.rule;

import com.lexvay.common.ConflictException;
import com.lexvay.rule.source.DatesProposed;
import com.lexvay.rule.source.DatesProposed.ProposedDate;
import com.lexvay.rule.source.profile.HintKind;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * What the dates a source stated mean for a rule version that is only proposed (LAW-1, D-800 and D-801). The day an agency
 * says a proposed rule may take effect is its expectation, not an effective date, so it cannot be recorded as one; and a
 * proposal that has waited a long time with no notice of effective date is shown with a line that says what to check,
 * derived on every read and never stored, so that a stale proposal does not look like a rule that is simply not yet in force.
 */
final class ProposedRuleDates {

    /** Days after publication from which a proposal with no notice of effective date is shown with {@link #CHECK}. */
    static final int DAYS_BEFORE_CHECK = 120;

    static final String CHECK = "Check for a notice of effective date or lapse (R15-4-5a)";

    private ProposedRuleDates() {
    }

    /**
     * @throws ConflictException when {@code position} records the agency's anticipated day as the effective date and no
     *         observation of the version states that day as an effective date
     */
    static void refuseAnticipatedAsEffective(LegalPosition position, List<DatesProposed> observations) {
        LocalDate effectiveFrom = position.effectiveFrom();
        if (effectiveFrom == null) {
            return;
        }
        boolean anticipated = dates(observations, HintKind.ANTICIPATED_EFFECTIVE).anyMatch(date -> date.date().equals(effectiveFrom));
        boolean stated = dates(observations, HintKind.EFFECTIVE).anyMatch(date -> date.date().equals(effectiveFrom));
        if (anticipated && !stated) {
            throw new ConflictException("That date is the day the agency expects a proposed rule may take effect, which its own form says "
                    + "is not the effective date. Record an effective date from a notice of effective date or from the rule itself");
        }
    }

    /** The line to show with a proposed version, or null when none is due. */
    static String attention(LegalPosition legal, List<DatesProposed> observations, LocalDate today) {
        if (legal.status() != LegalStatus.PROPOSED || noticeOfEffectiveDate(observations)) {
            return null;
        }
        Optional<LocalDate> published = Optional.ofNullable(legal.publishedAt()).or(() -> dates(observations, HintKind.PUBLISHED)
                .map(ProposedDate::date).min(Comparator.naturalOrder()));
        return published.filter(day -> !day.plusDays(DAYS_BEFORE_CHECK).isAfter(today)).isPresent() ? CHECK : null;
    }

    /** An observation whose notice says the rule was made final or took effect. */
    private static boolean noticeOfEffectiveDate(List<DatesProposed> observations) {
        return observations.stream().anyMatch(o -> o.suggestedStatus() == LegalStatus.FINAL_NOT_EFFECTIVE || o.suggestedStatus() == LegalStatus.IN_FORCE);
    }

    private static Stream<ProposedDate> dates(List<DatesProposed> observations, HintKind kind) {
        return observations.stream().flatMap(o -> o.dates().stream()).filter(date -> date.kind() == kind);
    }
}
