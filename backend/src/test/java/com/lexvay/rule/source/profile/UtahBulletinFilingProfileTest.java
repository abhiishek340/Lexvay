package com.lexvay.rule.source.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.lexvay.document.ExtractedPage;
import com.lexvay.rule.LegalStatus;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The State Bulletin profile on synthetic filings (RG-3, D-577, RG-3b, D-722): the kind of notice suggests a status, a
 * person decides. The agency form and the Bulletin excerpt reproduce the structure of the PDFs read on 2026-11-28.
 */
class UtahBulletinFilingProfileTest {

    private static final String FILING = "https://rules.utah.gov/publicat/bulletin/2099/20990101/99999.htm";
    private static final LocalDate JUNE_2099 = LocalDate.of(2099, 6, 30);
    private static final LocalDate EFFECTIVE_DAY = LocalDate.of(2099, 7, 1);

    private final UtahBulletinFilingProfile profile = new UtahBulletinFilingProfile();

    @Test
    void handlesBulletinFilingsAndTheUploadedFilingsButNotOtherPagesOfThoseHosts() {
        assertThat(profile.handles(URI.create(FILING))).isTrue();
        assertThat(profile.handles(URI.create("https://commerce.utah.gov/wp-content/uploads/2099/01/synthetic-filing-r156-60e-99999.pdf"))).isTrue();
        assertThat(profile.handles(URI.create("https://dopl.utah.gov/wp-content/uploads/2099/01/R156-60e-Synthetic-Notice.pdf"))).isTrue();
        assertThat(profile.handles(URI.create("https://commerce.utah.gov/wp-content/uploads/2099/01/synthetic-application.pdf"))).isFalse();
        assertThat(profile.handles(URI.create("https://rules.utah.gov/"))).isFalse();
        assertThat(profile.handles(URI.create("https://commerce.utah.gov/"))).isFalse();
        assertThat(profile.handles(URI.create("https://example.test/publicat/bulletin/2099/20990101/99999.htm"))).isFalse();
    }

    @Test
    void aProposedRuleSuggestsProposedAndItsPublicationDateIsAHintAndTheDayItMayBecomeEffectiveIsOnlyAnticipated() {
        Profiled profiled = UtahFixtures.profile(profile, FILING, "bulletin-proposed.html", JUNE_2099);

        assertThat(profiled.suggestedStatus()).isEqualTo(LegalStatus.PROPOSED);
        assertThat(profiled.hints()).extracting(DateHint::kind, DateHint::date, DateHint::quote).containsExactly(
                tuple(HintKind.PUBLISHED, LocalDate.of(2099, 6, 1), "Publication Date: 06/01/2099"),
                tuple(HintKind.ANTICIPATED_EFFECTIVE, EFFECTIVE_DAY, "may become effective on: 07/01/2099"));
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

    private static final String FORM = "https://commerce.utah.gov/wp-content/uploads/2099/12/proposed-rule-r156-60e-mental-health-rule-99995.pdf";

    @Test
    void theAgencyFormStartsAtItsTitleSuggestsProposedAndKeepsItsFilingNumberAsTheLabel() {
        Profiled profiled = UtahFixtures.profile(profile, FORM, "bulletin-agency-form.html", JUNE_2099);

        assertThat(profiled.operativeText().lines()).startsWith("NOTICE OF SUBSTANTIVE CHANGE", "TYPE OF FILING: Amendment",
                "Rule or section number: R156-60e Filing ID: 99995").doesNotContain("State of Utah", "Administrative Rule Analysis");
        assertThat(profiled.suggestedStatus()).isEqualTo(LegalStatus.PROPOSED);
        assertThat(profiled.versionKey()).isEqualTo("99995");
        assertThat(profiled.identifiers()).startsWith("Filing ID 99995", "R156-60e");
    }

    @Test
    void theDayTheFormSaysItMayBecomeEffectiveIsTheOnlyHintAndItIsAnticipatedNeverEffective() {
        Profiled profiled = UtahFixtures.profile(profile, FORM, "bulletin-agency-form.html", JUNE_2099);

        assertThat(profiled.hints()).as("no EFFECTIVE hint: not that day, and not the date of a standard the rule text incorporates")
                .singleElement().satisfies(hint -> {
                    assertThat(hint.kind()).isEqualTo(HintKind.ANTICIPATED_EFFECTIVE);
                    assertThat(hint.date()).isEqualTo(LocalDate.of(2100, 1, 7));
                    assertThat(hint.quote()).startsWith("This rule change MAY become effective on: 01/07/2100")
                            .contains("it is not the effective date");
                    assertThat(hint.kind().isLegalDate()).isFalse();
                    assertThat(hint.kind().label()).isEqualTo("Agency's anticipated date (not an effective date)");
                });
    }

    @Test
    void aSectionNumberThatTheAmendmentChangesIsReadAsTheAmendedRuleWillHaveIt() {
        Profiled profiled = UtahFixtures.profile(profile, FORM, "bulletin-agency-form.html", JUNE_2099);

        assertThat(profiled.identifiers()).contains("R156-60e-101.1", "R156-60e-307.1", "R156-60e-302.4")
                .doesNotContain("R156-60e-101", "R156-60e-30");
    }

    @Test
    void anExcerptOfTheBulletinLosesItsRunningHeadsAndStopsWhereTheNextFilingBegins() {
        Profiled profiled = UtahFixtures.profile(profile, FORM, "bulletin-excerpt.html", JUNE_2099);

        assertThat(profiled.operativeText().lines()).startsWith("NOTICE OF SUBSTANTIVE CHANGE").endsWith("Date of Last Change: 2099")
                .noneMatch(line -> line.contains("UTAH STATE BULLETIN") || line.equals("NOTICES OF PROPOSED RULES"))
                .doesNotContain("Rule or section number: R999-9 Filing ID: 99996");
        assertThat(profiled.identifiers()).as("the next agency's filing is not cited").doesNotContain("Filing ID 99996", "R999-9");
        assertThat(profiled.versionKey()).isEqualTo("99997");
        assertThat(profiled.suggestedStatus()).isEqualTo(LegalStatus.PROPOSED);
        assertThat(profiled.hints()).as("a proposed rule's dates are never effective dates: the day it may take effect is only expected")
                .extracting(DateHint::kind).containsExactly(HintKind.ANTICIPATED_EFFECTIVE);
    }

    @Test
    void aRunningHeadThatChangesIsNotAChangeOfTheFiling() {
        List<ExtractedPage> pages = List.of(
                ExtractedPage.textLayer(1, "NOTICES OF PROPOSED RULES\n62 UTAH STATE BULLETIN, June 15, 2099, Vol. 2099, No. 12\nNOTICE OF SUBSTANTIVE CHANGE\n(1) A synthetic line.", 0, 140),
                ExtractedPage.textLayer(2, "NOTICES OF PROPOSED RULES\n63 UTAH STATE BULLETIN, June 15, 2099, Vol. 2099, No. 12\n(2) Another synthetic line.", 141, 250));
        List<ExtractedPage> renumbered = List.of(pages.get(0),
                ExtractedPage.textLayer(2, "NOTICES OF PROPOSED RULES\nUTAH STATE BULLETIN, July 1, 2099, Vol. 2099, No. 13 71\n(2) Another synthetic line.", 141, 250));

        assertThat(profile.profile(URI.create(FORM), pages, JUNE_2099).operativeText())
                .isEqualTo(profile.profile(URI.create(FORM), renumbered, JUNE_2099).operativeText());
    }
}
