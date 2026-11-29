package com.lexvay.rule.source.profile;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Dates are read only from words on the page, in the forms the pages use (RG-3, D-578). */
class DateHintsTest {

    private static List<DateHint> read(String text) {
        return DateHints.read(List.of(text.split("\n")), text);
    }

    @ParameterizedTest(name = "\"{0}\" is {1} {2}")
    @CsvSource(delimiter = '|', value = {
            "Effective 7/1/2099|EFFECTIVE|2099-07-01",
            "Effective Date: 07/01/2099|EFFECTIVE|2099-07-01",
            "effective on 12/31/2099|EFFECTIVE|2099-12-31",
            "Effective date 2099-07-01|EFFECTIVE|2099-07-01",
            "Effective July 1, 2099|EFFECTIVE|2099-07-01",
            "Effective July 1,2099|EFFECTIVE|2099-07-01",
            "Repealed 7/1/2099|REPEALED|2099-07-01",
            "Repealed effective 7/1/2099|REPEALED|2099-07-01",
            "Published: June 1, 2099|PUBLISHED|2099-06-01",
            "Publication Date: 06/01/2099|PUBLISHED|2099-06-01",
            "Adopted on 12/15/2098|ADOPTED|2098-12-15",
            "Date of Adoption: 2098-12-15|ADOPTED|2098-12-15"})
    void aLabelFollowedByADateIsAHint(String text, HintKind kind, LocalDate date) {
        assertThat(read(text)).singleElement().satisfies(hint -> {
            assertThat(hint.kind()).isEqualTo(kind);
            assertThat(hint.date()).isEqualTo(date);
            assertThat(text.substring(hint.startOffset(), hint.endOffset())).isEqualTo(hint.quote());
        });
    }

    @ParameterizedTest(name = "\"{0}\" is not a hint")
    @CsvSource(delimiter = '|', value = {
            "Effective Date",
            "Notice of Effective Date",
            "Effective 13/45/2099",
            "Effective 2/30/2099",
            "Effective someday 7/1/2099",
            "The rule is in effect 7/1/2099",
            "Last updated: 2099-01-01 08:00:00",
            "Page generated: 7/1/2099",
            "C58-60-S405_2026050620260701.html",
            "https://le.utah.gov/xcode/Title58/Chapter60/C58-60-S405_20260506.html"})
    void wordsWithoutALabelOrWithoutARealDateAreNot(String text) {
        assertThat(read(text)).isEmpty();
    }

    @Test
    void theDayARuleMayBecomeEffectiveIsAnAnticipatedDateWhoseQuoteKeepsMayAndTheNoteThatSaysItIsNotTheEffectiveDate() {
        String stored = "10. This rule change MAY become effective on: 01/07/2100 \nNOTE: The date above is the day the synthetic agency "
                + "anticipates. It is NOT the effective date.\nAgency Authorization";

        List<DateHint> hints = DateHints.read(List.of(stored.split("\n")), stored);

        assertThat(hints).singleElement().satisfies(hint -> {
            assertThat(hint.kind()).isEqualTo(HintKind.ANTICIPATED_EFFECTIVE);
            assertThat(hint.date()).isEqualTo(LocalDate.of(2100, 1, 7));
            assertThat(hint.quote()).startsWith("This rule change MAY become effective on: 01/07/2100").endsWith("It is NOT the effective date.")
                    .contains("NOTE:");
            assertThat(stored.substring(hint.startOffset(), hint.endOffset())).isEqualTo(hint.quote());
        });
    }

    @Test
    void anAnticipatedDateWithoutTheNoteIsTheSentenceAlone() {
        String stored = "This rule change MAY become effective on: 01/07/2100\nAgency Authorization";

        assertThat(DateHints.read(List.of(stored.split("\n")), stored)).singleElement()
                .satisfies(hint -> assertThat(hint.quote()).isEqualTo("This rule change MAY become effective on: 01/07/2100"));
    }

    @Test
    void aNoteThatIsTooLongForTheDatabaseIsLeftOutAndTheSentenceStays() {
        String stored = "This rule change MAY become effective on: 01/07/2100\nNOTE: " + "x ".repeat(200) + "It is NOT the effective date.";

        assertThat(DateHints.read(List.of(stored.split("\n")), stored)).singleElement()
                .satisfies(hint -> assertThat(hint.quote()).isEqualTo("This rule change MAY become effective on: 01/07/2100"));
    }

    @Test
    void anAnticipatedDateIsNeverAnEffectiveHintAndNoAnticipatedDateIsALegalDate() {
        String stored = "This rule change MAY become effective on: 01/07/2100";

        assertThat(DateHints.read(List.of(stored), stored)).extracting(DateHint::kind).containsExactly(HintKind.ANTICIPATED_EFFECTIVE);
        assertThat(HintKind.values()).filteredOn(kind -> !kind.isLegalDate()).containsExactly(HintKind.ANTICIPATED_EFFECTIVE);
    }

    @Test
    void theSameWordsTwiceAreOneHintAndTwoDifferentLinesAreTwo() {
        assertThat(read("Effective 7/1/2099\nEffective 7/1/2099")).hasSize(1);
        assertThat(read("Effective 7/1/2099\nEffective 8/1/2099")).hasSize(2);
    }

    @Test
    void whiteSpaceInTheQuoteIsKeptAsTheStoredTextHasIt() {
        String stored = "Intro\nEffective   Date:\t7/1/2099\nOutro";

        assertThat(DateHints.read(List.of("Effective   Date:\t7/1/2099"), stored)).singleElement().satisfies(hint -> {
            assertThat(hint.quote()).isEqualTo("Effective   Date:\t7/1/2099");
            assertThat(stored.substring(hint.startOffset(), hint.endOffset())).isEqualTo(hint.quote());
        });
    }

    /** SEC-4: every hint costs a pass over the whole stored text, so a page cannot ask for thousands of them. */
    @Test
    void aPageOfThousandsOfDatedLinesYieldsAtMostFiftyHints() {
        StringBuilder page = new StringBuilder();
        for (int day = 1; day <= 28; day++) {
            for (int month = 1; month <= 12; month++) {
                page.append("Effective ").append(month).append('/').append(day).append("/2099\n");
            }
        }
        String text = page.toString().repeat(5) + "Effective 1/1/2100\n";

        assertThat(read(text)).hasSize(DateHints.MAX_HINTS);
    }

    @Test
    void aLineThatRepeatsIsLookedUpOnce() {
        String text = "Effective 7/1/2099\n".repeat(50_000);

        assertThat(read(text)).hasSize(1);
    }
}
