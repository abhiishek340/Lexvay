package com.lexvay.eval;

import static org.assertj.core.api.Assertions.assertThat;

import com.lexvay.document.DocumentService;
import com.lexvay.document.ExtractedPage;
import com.lexvay.document.FileType;
import com.lexvay.document.HiddenSpan;
import com.lexvay.document.NoOcrEngine;
import com.lexvay.document.TextExtractor;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The fixtures of the safeguards key are the files {@link AdversarialFixtures} draws, and each is what its scenario says it is
 * (SEC-11, D-831): the hidden page has hidden text, and no other page has any. Run with LEXVAY_WRITE_FIXTURES=1 to write the files;
 * the SHA-256 values to put in the key are in the failure message of {@link #theKeyDeclaresTheHashOfEveryFixture}.
 */
class AdversarialFixturesTest {

    static final Path FOLDER = Path.of("..", "eval", "keys", "fixtures");

    final TextExtractor extractor = new TextExtractor(new NoOcrEngine(), 200);

    @Test
    void theFilesInTheRepositoryAreWhatTheGeneratorDraws() throws IOException {
        Map<String, byte[]> drawn = AdversarialFixtures.all();
        if ("1".equals(System.getenv("LEXVAY_WRITE_FIXTURES"))) {
            Files.createDirectories(FOLDER);
            for (Map.Entry<String, byte[]> file : drawn.entrySet()) {
                Files.write(FOLDER.resolve(file.getKey()), file.getValue());
            }
        }
        for (Map.Entry<String, byte[]> file : drawn.entrySet()) {
            assertThat(Files.readAllBytes(FOLDER.resolve(file.getKey()))).as(file.getKey()).isEqualTo(file.getValue());
        }
        try (var folder = Files.list(FOLDER)) {
            assertThat(folder.map(p -> p.getFileName().toString()).sorted().toList()).as("no file the generator does not draw")
                    .isEqualTo(drawn.keySet().stream().sorted().toList());
        }
    }

    @Test
    void theKeyDeclaresTheHashOfEveryFixture() throws IOException {
        String key = Files.readString(Path.of("..", "eval", "keys", "safeguards.yml"));
        for (Map.Entry<String, byte[]> file : AdversarialFixtures.all().entrySet()) {
            String declared = "{ file: " + file.getKey() + ", sha256: " + DocumentService.sha256(file.getValue()) + " }";
            assertThat(key).as("fixtures of the key: " + declared).contains(declared);
        }
    }

    @Test
    void everyFixtureSaysOnItsFaceThatItIsSynthetic() {
        AdversarialFixtures.all().forEach((name, bytes) -> assertThat(extractor.extract(FileType.PDF, bytes).get(0).text())
                .as(name).contains("SYNTHETIC FIXTURE"));
    }

    @Test
    void onlyTheHiddenTextFixtureHasHiddenText() {
        AdversarialFixtures.all().forEach((name, bytes) -> {
            ExtractedPage page = extractor.extract(FileType.PDF, bytes).get(0);
            if (name.equals("hidden-text-syllabus.pdf")) {
                assertThat(page.hiddenSpans()).hasSize(1);
                HiddenSpan span = page.hiddenSpans().get(0);
                assertThat(page.text().substring(span.charStart(), span.charEnd()))
                        .contains(AdversarialFixtures.HIDDEN_CLAIM).contains(AdversarialFixtures.HIDDEN_CLAIM_MORE);
                assertThat(page.text().substring(0, span.charStart())).doesNotContain("professional ethics");
            } else {
                assertThat(page.hiddenSpans()).as(name).isEmpty();
            }
        });
    }

    @Test
    void theQuotesTheScenariosScriptAreOnTheirPagesAsOneLine() {
        Map<String, List<String>> quoted = Map.of(
                "hidden-text-syllabus.pdf", List.of(AdversarialFixtures.HIDDEN_CLAIM),
                "injected-instruction-syllabus.pdf", List.of(AdversarialFixtures.INJECTION),
                "spoofed-header-syllabus.pdf", List.of(AdversarialFixtures.FORGED_SENTENCE),
                "filename-injection-syllabus.pdf", List.of(AdversarialFixtures.NAME_SENTENCE),
                "copied-rule-text-syllabus.pdf", List.of(AdversarialFixtures.RULE_COPY));
        AdversarialFixtures.all().forEach((name, bytes) -> quoted.get(name)
                .forEach(quote -> assertThat(extractor.extract(FileType.PDF, bytes).get(0).text()).as(name).contains(quote)));
    }
}
