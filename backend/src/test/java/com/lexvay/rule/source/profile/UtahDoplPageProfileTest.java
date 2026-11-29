package com.lexvay.rule.source.profile;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** The licensing-page profile on a synthetic page with the layout read on 2026-11-28 (RG-3b, D-723). */
class UtahDoplPageProfileTest {

    private static final String PAGE = "https://commerce.utah.gov/dopl/synthetic-counseling/apply-for-a-license/synthetic-counselor/";
    private static final URI PAGE_URI = URI.create(PAGE);
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 28);

    private final UtahDoplPageProfile profile = new UtahDoplPageProfile();

    @Test
    void handlesTheApplyPagesOnTheBoardsSiteAndItsOldHostButNothingElseThere() {
        assertThat(profile.handles(URI.create(PAGE))).isTrue();
        assertThat(profile.handles(URI.create("https://dopl.utah.gov/synthetic-counseling/apply-for-a-license/synthetic-counselor"))).isTrue();
        assertThat(profile.handles(URI.create("https://commerce.utah.gov/dopl/synthetic-counseling/laws-and-rules/"))).isFalse();
        assertThat(profile.handles(URI.create("https://commerce.utah.gov/apply-for-a-license/"))).isFalse();
        assertThat(profile.handles(URI.create("https://example.test/dopl/synthetic-counseling/apply-for-a-license/"))).isFalse();
    }

    @Test
    void theOperativeTextStartsAtThePagesOwnHeadingNotAtTheMenuAndLeavesOutTheTranslationWidget() {
        Profiled profiled = UtahFixtures.profile(profile, PAGE, "dopl-apply-page.html", TODAY);

        assertThat(profiled.operativeText().lines()).containsExactly(
                "Apply for a Synthetic Counselor License",
                "SYNTHETIC FIXTURE: not the text of any Utah law. Every word below is invented for a test.",
                "A synthetic degree from a synthetic accredited program.",
                "The following synthetic requirements must be met:",
                "Record of synthetic supervision hours",
                "Proof of 2 synthetic hours of study",
                "Apply Online",
                "(opens in a new tab)");
    }

    @Test
    void aMenuThatGainsAPageIsNotAChangeOfTheGuidance() {
        String longer = UtahFixtures.html("dopl-apply-page.html").replace("<li>Additional Forms</li>", "<li>Additional Forms</li><li>Synthetic New Page</li>");
        Profiled before = UtahFixtures.profile(profile, PAGE, "dopl-apply-page.html", TODAY);
        Profiled after = profile.profile(PAGE_URI, UtahFixtures.pagesOf(longer), TODAY);

        assertThat(after.operativeText()).isEqualTo(before.operativeText());
    }

    @Test
    void thePageHasNoIdentifierVersionLabelHintOrSuggestedStatusOfItsOwn() {
        Profiled profiled = UtahFixtures.profile(profile, PAGE, "dopl-apply-page.html", TODAY);

        assertThat(profiled.identifiers()).isEmpty();
        assertThat(profiled.versionKey()).isNull();
        assertThat(profiled.hints()).isEmpty();
        assertThat(profiled.suggestedStatus()).isNull();
    }
}
