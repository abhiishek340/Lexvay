package com.lexvay.rule.source.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.lexvay.rule.LegalStatus;
import java.net.URI;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** The State Bulletin profile on synthetic filings (RG-3, D-577): the kind of notice suggests a status, a person decides. */
class UtahBulletinFilingProfileTest {

    private static final String FILING = "https://rules.utah.gov/publicat/bulletin/2099/20990101/99999.htm";
    private static final LocalDate JUNE_2099 = LocalDate.of(2099, 6, 30);
    private static final LocalDate EFFECTIVE_DAY = LocalDate.of(2099, 7, 1);

    private final UtahBulletinFilingProfile profile = new UtahBulletinFilingProfile();

    @Test
    void handlesBulletinFilingsAndTheCommerceUploadsButNotOtherPagesOfThoseHosts() {
        assertThat(profile.handles(URI.create(FILING))).isTrue();
        assertThat(profile.handles(URI.create("https://commerce.utah.gov/wp-content/uploads/2099/01/synthetic-filing.pdf"))).isTrue();
        assertThat(profile.handles(URI.create("https://rules.utah.gov/"))).isFalse();
        assertThat(profile.handles(URI.create("https://commerce.utah.gov/"))).isFalse();
        assertThat(profile.handles(URI.create("https://example.test/publicat/bulletin/2099/20990101/99999.htm"))).isFalse();
    }

    @Test
    void aProposedRuleSuggestsProposedAndItsDatesAreHints() {
        Profiled profiled = UtahFixtures.profile(profile, FILING, "bulletin-proposed.html", JUNE_2099);

        assertThat(profiled.suggestedStatus()).isEqualTo(LegalStatus.PROPOSED);
        assertThat(profiled.hints()).extracting(DateHint::kind, DateHint::date, DateHint::quote).containsExactly(
                tuple(HintKind.PUBLISHED, LocalDate.of(2099, 6, 1), "Publication Date: 06/01/2099"),
                tuple(HintKind.EFFECTIVE, EFFECTIVE_DAY, "effective on: 07/01/2099"));
        assertThat(profiled.identifiers()).containsExactly("DAR File No. 99999", "R156-60e");
        assertThat(profiled.versionKey()).isEqualTo("99999");
    }

    @Test
    void aChangeInAProposedRuleSuggestsProposedToo() {
        assertThat(UtahFixtures.profile(profile, FILING, "bulletin-change-in-proposed.html", JUNE_2099).suggestedStatus())
                .isEqualTo(LegalStatus.PROPOSED);
    }

    @Test
    void aNoticeOfEffectiveDateSuggestsFinalNotEffectiveUntilTheDayItStatesAndInForceFromThen() {
        assertThat(UtahFixtures.profile(profile, FILING, "bulletin-notice-of-effective-date.html", JUNE_2099).suggestedStatus())
                .isEqualTo(LegalStatus.FINAL_NOT_EFFECTIVE);
        assertThat(UtahFixtures.profile(profile, FILING, "bulletin-notice-of-effective-date.html", EFFECTIVE_DAY).suggestedStatus())
                .as("on the stated date").isEqualTo(LegalStatus.IN_FORCE);
        assertThat(UtahFixtures.profile(profile, FILING, "bulletin-notice-of-effective-date.html", LocalDate.of(2100, 1, 1)).suggestedStatus())
                .as("after it").isEqualTo(LegalStatus.IN_FORCE);
    }

    @Test
    void aFiveYearReviewSuggestsNothingEvenWhenItStatesADate() {
        Profiled profiled = UtahFixtures.profile(profile, FILING, "bulletin-five-year-review.html", JUNE_2099);

        assertThat(profiled.suggestedStatus()).isNull();
        assertThat(profiled.hints()).extracting(DateHint::kind).containsExactly(HintKind.EFFECTIVE);
    }

    @Test
    void aPageThatNamesNoNoticeTypeSuggestsNothing() {
        assertThat(UtahFixtures.profile(profile, FILING, "wrong-page.html", JUNE_2099).suggestedStatus()).isNull();
    }

    @Test
    void theFilingNumberInTheAddressIsTheLabelOnlyWhenThePageHasNone() {
        assertThat(UtahFixtures.profile(profile, "https://rules.utah.gov/publicat/bulletin/2099/20990101/77777.htm", "wrong-page.html", JUNE_2099)
                .versionKey()).isEqualTo("77777");
        assertThat(UtahFixtures.profile(profile, "https://rules.utah.gov/publicat/bulletin/2099/20990101/77777.htm", "bulletin-proposed.html", JUNE_2099)
                .versionKey()).as("the page's own number wins").isEqualTo("99999");
    }

    @Test
    void theOperativeTextOfAFilingStartsAtItsNoticeAndLeavesOutTheFooter() {
        Profiled profiled = UtahFixtures.profile(profile, FILING, "bulletin-proposed.html", JUNE_2099);

        assertThat(profiled.operativeText().lines()).startsWith("Notice Type: Proposed Rule", "DAR File No. 99999")
                .doesNotContain("Copyright © 2099 Synthetic State");
    }
}
