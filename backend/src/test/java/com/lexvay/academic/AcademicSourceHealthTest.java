package com.lexvay.academic;

import static org.assertj.core.api.Assertions.assertThat;

import com.lexvay.academic.AcademicSourceHealth.Facts;
import java.time.OffsetDateTime;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** The health table of an academic source: what each combination of facts reads as, at a fixed time. */
class AcademicSourceHealthTest {

    static final OffsetDateTime NOW = OffsetDateTime.parse("2026-11-28T12:00:00Z");

    static Stream<Arguments> table() {
        return Stream.of(
                Arguments.of("never synced", new Facts(0, null, 60), AcademicSourceHealth.NOT_SYNCED),
                Arguments.of("never synced and a failure", new Facts(1, null, 60), AcademicSourceHealth.FAILING),
                Arguments.of("synced a minute ago", new Facts(0, NOW.minusMinutes(1), 60), AcademicSourceHealth.CURRENT),
                Arguments.of("synced exactly twice the schedule ago", new Facts(0, NOW.minusMinutes(120), 60), AcademicSourceHealth.CURRENT),
                Arguments.of("synced a minute over twice the schedule ago", new Facts(0, NOW.minusMinutes(121), 60), AcademicSourceHealth.STALE),
                Arguments.of("a long schedule keeps it current", new Facts(0, NOW.minusDays(10), 10080), AcademicSourceHealth.CURRENT),
                Arguments.of("one failure since the last success", new Facts(1, NOW.minusMinutes(1), 60), AcademicSourceHealth.FAILING),
                Arguments.of("a failure outranks staleness", new Facts(2, NOW.minusDays(30), 60), AcademicSourceHealth.FAILING));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("table")
    void readsAsTheTableSays(String name, Facts facts, AcademicSourceHealth expected) {
        assertThat(AcademicSourceHealth.of(facts, NOW)).isEqualTo(expected);
    }
}
