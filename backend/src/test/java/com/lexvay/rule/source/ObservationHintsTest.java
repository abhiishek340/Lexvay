package com.lexvay.rule.source;

import static org.assertj.core.api.Assertions.assertThat;

import com.lexvay.rule.source.profile.DateHint;
import com.lexvay.rule.source.profile.HintKind;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Product rule 2 for dates a source states: a hint survives only when its quote is in the stored text where it says (D-578). */
class ObservationHintsTest {

    private static final String STORED = "Intro line\nEffective 7/1/2099\nSecond   page\nRepealed 8/1/2100";
    private static final LocalDate DATE = LocalDate.of(2099, 7, 1);

    private static DateHint effective(String quote, int start, int end) {
        return new DateHint(HintKind.EFFECTIVE, DATE, quote, start, end);
    }

    @Test
    void aHintWhoseQuoteIsWhereItSaysItIsIsKept() {
        DateHint hint = effective("Effective 7/1/2099", 11, 29);

        assertThat(STORED.substring(11, 29)).isEqualTo("Effective 7/1/2099");
        assertThat(ObservationHints.verified(STORED, List.of(hint))).containsExactly(hint);
    }

    @Test
    void aQuoteThatIsNotInTheTextIsDropped() {
        assertThat(ObservationHints.verified(STORED, List.of(effective("Effective 7/1/2098", 11, 29)))).isEmpty();
        assertThat(ObservationHints.verified(STORED, List.of(effective("effective 7/1/2099", 11, 29)))).as("no fuzzy matching").isEmpty();
    }

    @Test
    void aQuoteInTheTextButNotAtTheStatedOffsetsIsDropped() {
        assertThat(ObservationHints.verified(STORED, List.of(effective("Effective 7/1/2099", 12, 30)))).isEmpty();
        assertThat(ObservationHints.verified(STORED, List.of(effective("Effective 7/1/2099", 0, 18)))).isEmpty();
    }

    @Test
    void onlyTheFailingHintsAreDropped() {
        DateHint good = effective("Effective 7/1/2099", 11, 29);
        DateHint forged = new DateHint(HintKind.REPEALED, LocalDate.of(2100, 8, 1), "Repealed 9/9/2100", 49, 66);

        assertThat(ObservationHints.verified(STORED, List.of(forged, good))).containsExactly(good);
    }
}
