package com.lexvay.academic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** The manifest contract (D-597): a strict schema, product rule 8 first, and one id for one thing. */
class ManifestParserTest {

    static final String SOURCE = "6b7e1c0e-3f4a-4a52-9a43-0e6f1d8c2a11";
    static final String SHA = "a".repeat(64);

    private final ManifestParser parser = new ManifestParser(JsonMapper.builder().build());

    private static String manifest(String extra) {
        return """
                {"schemaVersion":1,"exportId":"e-1","sourceId":"%s","generatedAt":"2026-11-28T02:00:00Z","mode":"FULL",
                 "programs":[{"id":"P1","name":"Fictional counseling","licenseType":"LPC","catalogYear":"2026-27"}],
                 "courses":[{"id":"C1","programId":"P1","code":"COUN 600","title":"Fictional","catalogYear":"2026-27","credits":3,"creditUnit":"SEMESTER","required":true}],
                 "documents":[{"id":"D1","version":1,"sha256":"%s","relativePath":"docs/c1.pdf","type":"SYLLABUS","courseId":"C1"}],
                 "deletedIds":[]%s}""".formatted(SOURCE, SHA, extra);
    }

    private ExportManifest parse(String text) {
        return parser.parse(text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void aValidManifestIsRead() {
        ExportManifest manifest = parse(manifest(""));

        assertThat(manifest.exportId()).isEqualTo("e-1");
        assertThat(manifest.mode()).isEqualTo(ExportManifest.Mode.FULL);
        assertThat(manifest.programs()).singleElement().satisfies(p -> assertThat(p.name()).isEqualTo("Fictional counseling"));
        assertThat(manifest.courses()).singleElement().satisfies(c -> {
            assertThat(c.credits()).isEqualByComparingTo("3");
            assertThat(c.required()).isTrue();
        });
        assertThat(manifest.pathwayGroups()).isEmpty();
        assertThat(manifest.documents()).singleElement().satisfies(d -> assertThat(d.courseId()).isEqualTo("C1"));
    }

    @Test
    void creditsAndUnitMayBeLeftOut() {
        ExportManifest manifest = parse(manifest("").replace(",\"credits\":3,\"creditUnit\":\"SEMESTER\"", ""));

        assertThat(manifest.courses().get(0).credits()).isNull();
        assertThat(manifest.courses().get(0).creditUnit()).isEqualTo(com.lexvay.program.CreditUnit.SEMESTER);
    }

    @Test
    void pathwayGroupsAreRead() {
        ExportManifest manifest = parse(manifest(",\"pathwayGroups\":[{\"id\":\"G1\",\"programId\":\"P1\",\"catalogYear\":\"2026-27\","
                + "\"label\":\"Electives: choose 1\",\"kind\":\"CHOOSE_COUNT\",\"minCount\":1,\"courseIds\":[\"C1\"]}]"));

        assertThat(manifest.pathwayGroups()).singleElement().satisfies(g -> {
            assertThat(g.kind()).isEqualTo(com.lexvay.pathway.GroupKind.CHOOSE_COUNT);
            assertThat(g.minCount()).isEqualTo(1);
        });
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("keysThatSuggestStudentData")
    void aKeyThatSuggestsStudentDataRefusesTheWholeManifest(String name, String manifest) {
        assertThatThrownBy(() -> parse(manifest)).isInstanceOf(ExportRejected.class)
                .hasMessageContaining("data about students").hasMessageContaining("whole manifest is refused");
    }

    static Stream<Arguments> keysThatSuggestStudentData() {
        String base = manifest("");
        return Stream.of(
                Arguments.of("top level", manifest(",\"studentCount\":3")),
                Arguments.of("inside a course", base.replace("\"required\":true", "\"required\":true,\"rosterSize\":20")),
                Arguments.of("inside a program, other case", base.replace("\"catalogYear\":\"2026-27\"}],", "\"catalogYear\":\"2026-27\",\"Enrollment\":4}],")),
                Arguments.of("inside a document", base.replace("\"courseId\":\"C1\"}", "\"courseId\":\"C1\",\"transcriptId\":\"x\"}")),
                Arguments.of("a grade", base.replace("\"required\":true", "\"required\":true,\"gradeDistribution\":{}")),
                Arguments.of("nested deeper", base.replace("\"required\":true", "\"required\":true,\"extra\":{\"list\":[{\"ssn\":\"0\"}]}")),
                Arguments.of("date of birth", manifest(",\"dob\":\"2000-01-01\"")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("breaches")
    void anythingTheSchemaDoesNotAllowRefusesTheManifest(String name, String manifest) {
        assertThatThrownBy(() -> parse(manifest)).isInstanceOf(ExportRejected.class).hasMessageContaining("schema 1");
    }

    static Stream<Arguments> breaches() {
        String base = manifest("");
        return Stream.of(
                Arguments.of("an unknown top level field", manifest(",\"note\":\"hello\"")),
                Arguments.of("an unknown field of a program", base.replace("\"licenseType\":\"LPC\"", "\"licenseType\":\"LPC\",\"dean\":\"x\"")),
                Arguments.of("an unknown field of a course", base.replace("\"required\":true", "\"required\":true,\"campus\":\"north\"")),
                Arguments.of("an unknown field of a document", base.replace("\"courseId\":\"C1\"}", "\"courseId\":\"C1\",\"author\":\"x\"}")),
                Arguments.of("another schema version", base.replace("\"schemaVersion\":1", "\"schemaVersion\":2")),
                Arguments.of("an unknown mode", base.replace("\"mode\":\"FULL\"", "\"mode\":\"PARTIAL\"")),
                Arguments.of("a missing export id", base.replace("\"exportId\":\"e-1\",", "")),
                Arguments.of("a source id that is not a UUID", base.replace(SOURCE, "northfield")),
                Arguments.of("a missing list", base.replace("\"deletedIds\":[]", "\"gone\":[]")),
                Arguments.of("credits of zero", base.replace("\"credits\":3", "\"credits\":0")),
                Arguments.of("credits with three decimals", base.replace("\"credits\":3", "\"credits\":3.125")),
                Arguments.of("an unknown credit unit", base.replace("\"SEMESTER\"", "\"TRIMESTER\"")),
                Arguments.of("a course without the required flag", base.replace(",\"required\":true", "")),
                Arguments.of("a document type that is not allowed", base.replace("\"SYLLABUS\"", "\"RULE_TEXT\"")),
                Arguments.of("a document of neither a course nor a program", base.replace(",\"courseId\":\"C1\"", "")),
                Arguments.of("a document of both", base.replace("\"courseId\":\"C1\"", "\"courseId\":\"C1\",\"programId\":\"P1\"")),
                Arguments.of("a hash that is not SHA-256", base.replace(SHA, "abc")),
                Arguments.of("a version of zero", base.replace("\"version\":1", "\"version\":0")),
                Arguments.of("a blank name", base.replace("Fictional counseling", "  ")),
                Arguments.of("a control character in a code", base.replace("COUN 600", "COUN\\u0007600")));
    }

    @Test
    void anIdUsedTwiceIsRefused() {
        String twice = manifest("").replace("\"id\":\"D1\"", "\"id\":\"C1\"");

        assertThatThrownBy(() -> parse(twice)).isInstanceOf(ExportRejected.class).hasMessageContaining("more than one item");
    }

    @Test
    void anIdBothListedAndWithdrawnIsRefused() {
        String both = manifest("").replace("\"deletedIds\":[]", "\"deletedIds\":[\"C1\"]");

        assertThatThrownBy(() -> parse(both)).isInstanceOf(ExportRejected.class).hasMessageContaining("both listed and withdrawn");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "not json", "[]", "{\"schemaVersion\":1", "null"})
    void textThatIsNotAManifestIsRefused(String text) {
        assertThatThrownBy(() -> parse(text)).isInstanceOf(ExportRejected.class);
    }

    @Test
    void bytesThatAreNotUtf8AreRefused() {
        assertThatThrownBy(() -> parser.parse(new byte[] {'{', (byte) 0xff, (byte) 0xfe, '}'}))
                .isInstanceOf(ExportRejected.class).hasMessageContaining("UTF-8");
    }

    @Test
    void theReasonNamesTheKeyAndNeverItsValue() {
        assertThatThrownBy(() -> parse(manifest(",\"studentName\":\"Fictional Person\"")))
                .hasMessageContaining("/studentName").hasMessageNotContaining("Fictional Person");
    }

    /** SEC-4: the text patterns of the schema once took time quadratic in the length of a string that ends in a control character. */
    @Test
    void aVeryLongNameThatEndsInAControlCharacterIsRefusedAtOnce() {
        String name = "a".repeat(60_000) + "\\u0001";
        String hostile = manifest("").replace("Fictional counseling", name);

        assertTimeoutPreemptively(Duration.ofSeconds(3), () ->
                assertThatThrownBy(() -> parse(hostile)).isInstanceOf(ExportRejected.class).hasMessageContaining("schema 1"));
    }

    @Test
    void aStringOfOnlyWhiteSpaceAndATrailingLineBreakAreRefused() {
        assertThatThrownBy(() -> parse(manifest("").replace("Fictional counseling", "   \\t "))).isInstanceOf(ExportRejected.class);
        assertThatThrownBy(() -> parse(manifest("").replace("Fictional counseling", "Fictional\\n"))).isInstanceOf(ExportRejected.class);
    }

    /** SEC-4: nesting deeper than the JSON reader allows is refused as unreadable, not recursed into. */
    @Test
    void aManifestNestedTooDeepIsRefused() {
        String deep = "[".repeat(100_000) + "]".repeat(100_000);

        assertThatThrownBy(() -> parse(deep)).isInstanceOf(ExportRejected.class).hasMessageContaining("not valid");
    }
}
