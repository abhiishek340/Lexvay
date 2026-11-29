package com.lexvay.rule.source.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.lexvay.document.ExtractedPage;
import com.lexvay.document.QuoteVerifier;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The Utah Code profile on synthetic pages (RG-3, D-577). Nothing here is the text of any Utah law. */
class UtahCodeSectionProfileTest {

    private static final String SECTION = "https://le.utah.gov/xcode/Title58/Chapter60/58-60-S405.html";
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 28);

    private final UtahCodeSectionProfile profile = new UtahCodeSectionProfile();

    @Test
    void handlesTheCodeOnLeUtahGovAndNothingElseOnThatHost() {
        assertThat(profile.handles(URI.create(SECTION))).isTrue();
        assertThat(profile.handles(URI.create("https://LE.UTAH.GOV/xcode/Title58/Chapter60/C58-60-S405_2026050620260701.html"))).isTrue();
        assertThat(profile.handles(URI.create("https://le.utah.gov/xcode/Title58/Chapter60/58-60-S405.pdf"))).isTrue();
        assertThat(profile.handles(URI.create("https://le.utah.gov/bills/"))).isFalse();
        assertThat(profile.handles(URI.create("https://example.test/xcode/Title58/Chapter60/58-60-S405.html"))).isFalse();
    }

    @Test
    void theOperativeTextIsTheSectionWithoutTheFurnitureAroundIt() {
        Profiled profiled = UtahFixtures.profile(profile, SECTION, "code-section.html", TODAY);

        assertThat(profiled.operativeText().lines()).containsExactly(
                "Effective 7/1/2099",
                "58-60-405. Synthetic qualifications heading.",
                "(1)",
                "A synthetic applicant shall complete 60 synthetic semester hours of study.",
                "(2)",
                "A synthetic applicant shall complete 1000 synthetic hours of supervised practice.",
                "Amended by Synthetic Chapter 1, 2098 General Session");
        assertThat(profiled.identifiers()).as("the links to the neighbouring sections are not cited").containsExactly("58-60-405");
        assertThat(profiled.suggestedStatus()).isNull();
    }

    @Test
    void theLinksToTheNeighbouringSectionsAndTheDownloadOptionsAreFurnitureAboveAndBelowTheSection() {
        Profiled before = UtahFixtures.profile(profile, SECTION, "code-section.html", TODAY);

        assertThat(before.operativeText()).doesNotContain("Previous Section").doesNotContain("Next Section").doesNotContain("Download Options");
    }

    @Test
    void furnitureThatChangesLeavesTheOperativeTextAsItWas() {
        Profiled before = UtahFixtures.profile(profile, SECTION, "code-section.html", TODAY);
        Profiled after = UtahFixtures.profile(profile, SECTION, "code-section-furniture-changed.html", TODAY);

        assertThat(after.operativeText()).isEqualTo(before.operativeText());
        assertThat(after.hints()).extracting(DateHint::kind, DateHint::date, DateHint::quote)
                .isEqualTo(before.hints().stream().map(hint -> tuple(hint.kind(), hint.date(), hint.quote())).toList());
    }

    @Test
    void anEffectiveLineIsAHintWithItsQuoteAndItsPlaceInTheStoredText() {
        List<ExtractedPage> pages = UtahFixtures.pages("code-section.html");

        Profiled profiled = profile.profile(URI.create(SECTION), pages, TODAY);

        assertThat(profiled.hints()).hasSize(1);
        DateHint hint = profiled.hints().get(0);
        assertThat(hint.kind()).isEqualTo(HintKind.EFFECTIVE);
        assertThat(hint.date()).isEqualTo(LocalDate.of(2099, 7, 1));
        assertThat(hint.quote()).isEqualTo("Effective 7/1/2099");
        String stored = UtahFixtures.storedText(pages);
        assertThat(stored.substring(hint.startOffset(), hint.endOffset())).isEqualTo(hint.quote());
        assertThat(QuoteVerifier.find(stored, hint.quote())).hasValueSatisfying(match -> {
            assertThat(match.charStart()).isEqualTo(hint.startOffset());
            assertThat(match.charEnd()).isEqualTo(hint.endOffset());
        });
    }

    @Test
    void aRepealedLineIsARepealedHint() {
        Profiled profiled = UtahFixtures.profile(profile, "https://le.utah.gov/xcode/Title58/Chapter60/58-60-S406.html",
                "code-section-repealed.html", TODAY);

        assertThat(profiled.hints()).singleElement().satisfies(hint -> {
            assertThat(hint.kind()).isEqualTo(HintKind.REPEALED);
            assertThat(hint.date()).isEqualTo(LocalDate.of(2099, 7, 1));
        });
        assertThat(profiled.identifiers()).containsExactly("58-60-406");
    }

    @Test
    void theDatePairInAVersionedFileNameIsTheVersionLabelAndNeverADate() {
        String versioned = "https://le.utah.gov/xcode/Title58/Chapter60/C58-60-S405_2026050620260701.html";

        Profiled profiled = UtahFixtures.profile(profile, versioned, "code-section-no-dates.html", TODAY);

        assertThat(profiled.versionKey()).isEqualTo("2026050620260701");
        assertThat(profiled.hints()).as("the text states no date, so there is none").isEmpty();
        assertThat(UtahFixtures.profile(profile, SECTION, "code-section-no-dates.html", TODAY).versionKey())
                .as("the usual address has no suffix").isNull();
    }

    @Test
    void theFetchDateIsNeverAHint() {
        Profiled profiled = UtahFixtures.profile(profile, SECTION, "code-section-no-dates.html", LocalDate.of(2099, 1, 1));

        assertThat(profiled.hints()).isEmpty();
    }

    @Test
    void aPdfTwinLosesItsPageNumbersAndKeepsItsHintsAcrossPages() {
        List<ExtractedPage> pages = List.of(
                ExtractedPage.textLayer(1, "Effective 7/1/2099\n58-60-405. Synthetic heading.\n(1) First synthetic subsection.\nPage 1 of 2", 0, 109),
                ExtractedPage.textLayer(2, "(2) Second synthetic subsection.\nRepealed 8/1/2100\nPage 2 of 2", 110, 174));

        Profiled profiled = profile.profile(URI.create("https://le.utah.gov/xcode/Title58/Chapter60/58-60-S405.pdf"), pages, TODAY);

        assertThat(profiled.operativeText().lines()).containsExactly("Effective 7/1/2099", "58-60-405. Synthetic heading.",
                "(1) First synthetic subsection.", "(2) Second synthetic subsection.", "Repealed 8/1/2100");
        assertThat(profiled.hints()).extracting(DateHint::kind).containsExactly(HintKind.EFFECTIVE, HintKind.REPEALED);
        String stored = UtahFixtures.storedText(pages);
        assertThat(profiled.hints()).allSatisfy(hint -> assertThat(stored.substring(hint.startOffset(), hint.endOffset())).isEqualTo(hint.quote()));
    }

    @Test
    void theShellAtTheStableAddressNamesTheFileInForceAndItsVersionLabel() {
        var version = profile.currentVersion(URI.create(SECTION), UtahFixtures.html("code-shell.html"));

        assertThat(version).hasValueSatisfying(named -> {
            assertThat(named.file()).isEqualTo(URI.create("https://le.utah.gov/xcode/Title58/Chapter60/C58-60-S405_2099010120990701.html"));
            assertThat(named.label()).isEqualTo("2099010120990701");
        });
    }

    @Test
    void aVersionFileAnotherPageOrAShellThatNamesNothingFollowsNothing() {
        String shell = UtahFixtures.html("code-shell.html");

        assertThat(profile.currentVersion(URI.create("https://le.utah.gov/xcode/Title58/Chapter60/C58-60-S405_2099010120990701.html"), shell))
                .as("a version file is the text itself").isEmpty();
        assertThat(profile.currentVersion(URI.create("https://le.utah.gov/xcode/Title58/Chapter60/58-60-S405.pdf"), shell)).isEmpty();
        assertThat(profile.currentVersion(URI.create(SECTION), UtahFixtures.html("code-section.html")))
                .as("a page with the text in it names no other file").isEmpty();
        assertThat(profile.currentVersion(URI.create(SECTION), shell.replace("versionDefault=", "somethingElse="))).isEmpty();
    }

    @Test
    void aVersionNameThatLeavesTheFolderOrIsNotAVersionOfASectionIsNotFollowed() {
        for (String named : List.of("C../../bills/HB0001_20990101", "Cx/y_20990101", "bills_20990101", "C58-60-S405_x")) {
            String shell = UtahFixtures.html("code-shell.html").replace("C58-60-S405_2099010120990701\";", named + "\";");

            assertThat(profile.currentVersion(URI.create(SECTION), shell)).as(named).isEmpty();
        }
    }
}
