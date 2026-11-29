package com.lexvay.rule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.lexvay.common.ConflictException;
import com.lexvay.rule.source.DatesProposed;
import com.lexvay.rule.source.DatesProposed.ProposedDate;
import com.lexvay.rule.source.profile.HintKind;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** What the dates a source stated mean for a proposed rule (LAW-1, D-800, D-801). All dates and words are invented. */
class ProposedRuleDatesTest {

    private static final LocalDate ANTICIPATED = LocalDate.of(2099, 7, 1);
    private static final LocalDate PUBLISHED = LocalDate.of(2099, 1, 2);

    private static ProposedDate date(HintKind kind, LocalDate day) {
        return new ProposedDate(kind, day, kind.label(), "synthetic quote", 0, 14, kind.isLegalDate() ? "\"synthetic quote\" (https://example.test)" : null);
    }

    private static DatesProposed observation(LegalStatus suggested, ProposedDate... dates) {
        return new DatesProposed(UUID.randomUUID(), false, OffsetDateTime.of(2099, 2, 1, 0, 0, 0, 0, ZoneOffset.UTC), "99999", suggested, List.of(dates));
    }

    private static LegalPosition recorded(LegalStatus status, LocalDate effectiveFrom, LocalDate publishedAt) {
        return new LegalPosition(status, effectiveFrom, null, publishedAt, null, effectiveFrom == null && publishedAt == null ? null : "Synthetic basis");
    }

    @Test
    void theDayTheAgencyExpectsIsRefusedAsTheEffectiveDate() {
        List<DatesProposed> observed = List.of(observation(LegalStatus.PROPOSED, date(HintKind.ANTICIPATED_EFFECTIVE, ANTICIPATED)));

        assertThatThrownBy(() -> ProposedRuleDates.refuseAnticipatedAsEffective(recorded(LegalStatus.FINAL_NOT_EFFECTIVE, ANTICIPATED, null), observed))
                .isInstanceOf(ConflictException.class).hasMessageContaining("not the effective date");
    }

    @Test
    void anotherDayAnUnrelatedPositionAndAPositionWithoutAnEffectiveDateAreNotRefused() {
        List<DatesProposed> observed = List.of(observation(LegalStatus.PROPOSED, date(HintKind.ANTICIPATED_EFFECTIVE, ANTICIPATED)));

        assertThatCode(() -> {
            ProposedRuleDates.refuseAnticipatedAsEffective(recorded(LegalStatus.FINAL_NOT_EFFECTIVE, ANTICIPATED.plusDays(1), null), observed);
            ProposedRuleDates.refuseAnticipatedAsEffective(recorded(LegalStatus.PROPOSED, null, PUBLISHED), observed);
            ProposedRuleDates.refuseAnticipatedAsEffective(recorded(LegalStatus.UNKNOWN, null, null), List.of());
        }).doesNotThrowAnyException();
    }

    @Test
    void theSameDayIsAllowedOnceANoticeOfEffectiveDateStatesItAsEffective() {
        List<DatesProposed> observed = List.of(observation(LegalStatus.PROPOSED, date(HintKind.ANTICIPATED_EFFECTIVE, ANTICIPATED)),
                observation(LegalStatus.FINAL_NOT_EFFECTIVE, date(HintKind.EFFECTIVE, ANTICIPATED)));

        assertThatCode(() -> ProposedRuleDates.refuseAnticipatedAsEffective(recorded(LegalStatus.FINAL_NOT_EFFECTIVE, ANTICIPATED, null), observed))
                .doesNotThrowAnyException();
    }

    @Test
    void aProposalPublishedMoreThanOneHundredTwentyDaysAgoWithNoNoticeIsToldWhatToCheck() {
        List<DatesProposed> observed = List.of(observation(LegalStatus.PROPOSED, date(HintKind.ANTICIPATED_EFFECTIVE, ANTICIPATED)));

        assertThat(ProposedRuleDates.attention(recorded(LegalStatus.PROPOSED, null, PUBLISHED), observed, PUBLISHED.plusDays(120)))
                .isEqualTo("Check for a notice of effective date or lapse (R15-4-5a)");
        assertThat(ProposedRuleDates.attention(recorded(LegalStatus.PROPOSED, null, PUBLISHED), observed, PUBLISHED.plusDays(119)))
                .as("not before the 120th day").isNull();
    }

    @Test
    void theDayOfPublicationComesFromTheSourceWhenNobodyRecordedOne() {
        List<DatesProposed> observed = List.of(observation(LegalStatus.PROPOSED, date(HintKind.PUBLISHED, PUBLISHED)));

        assertThat(ProposedRuleDates.attention(LegalPosition.unknown(), observed, PUBLISHED.plusDays(500)))
                .as("a version no one has recorded as proposed is not shown as one").isNull();
        assertThat(ProposedRuleDates.attention(new LegalPosition(LegalStatus.PROPOSED, null, null, null, null, null), observed, PUBLISHED.plusDays(120)))
                .isEqualTo(ProposedRuleDates.CHECK);
    }

    @Test
    void noLineWhenANoticeOfEffectiveDateWasObservedWhenTheRuleIsNotProposedOrWhenNoDayOfPublicationIsKnown() {
        LocalDate longAfter = PUBLISHED.plusYears(3);
        List<DatesProposed> withNotice = List.of(observation(LegalStatus.PROPOSED, date(HintKind.ANTICIPATED_EFFECTIVE, ANTICIPATED)),
                observation(LegalStatus.FINAL_NOT_EFFECTIVE, date(HintKind.EFFECTIVE, ANTICIPATED)));

        assertThat(ProposedRuleDates.attention(recorded(LegalStatus.PROPOSED, null, PUBLISHED), withNotice, longAfter)).isNull();
        assertThat(ProposedRuleDates.attention(recorded(LegalStatus.IN_FORCE, ANTICIPATED, PUBLISHED), List.of(), longAfter)).isNull();
        assertThat(ProposedRuleDates.attention(new LegalPosition(LegalStatus.PROPOSED, null, null, null, null, null), List.of(), longAfter)).isNull();
    }
}
