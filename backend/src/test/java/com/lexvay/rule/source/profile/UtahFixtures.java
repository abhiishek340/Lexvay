package com.lexvay.rule.source.profile;

import com.lexvay.document.ExtractedPage;
import com.lexvay.document.FileType;
import com.lexvay.document.NoOcrEngine;
import com.lexvay.document.TextExtractor;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

/**
 * The synthetic pages of {@code src/test/resources/sources/utah}: each reproduces the structure of a Utah source (its
 * layout, headings, identifier formats, date phrasing and furniture) with invented words that open with "SYNTHETIC
 * FIXTURE: not the text of any Utah law". No test fetches a Utah host (RG-3).
 */
public final class UtahFixtures {

    public static final String DISCLAIMER = "SYNTHETIC FIXTURE: not the text of any Utah law";

    private static final TextExtractor EXTRACTOR = new TextExtractor(new NoOcrEngine(), 10, TextExtractor.DEFAULT_PDF_MEMORY);

    private UtahFixtures() {
    }

    public static String html(String name) {
        try (InputStream in = UtahFixtures.class.getResourceAsStream("/sources/utah/" + name)) {
            if (in == null) {
                throw new IllegalArgumentException("No fixture " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The pages the monitor extracts from the fixture served as HTML. */
    public static List<ExtractedPage> pages(String name) {
        return pagesOf(html(name));
    }

    /** The pages the monitor extracts from {@code html}, a fixture changed by the test. */
    public static List<ExtractedPage> pagesOf(String html) {
        return EXTRACTOR.extract(FileType.HTML, html.getBytes(StandardCharsets.UTF_8));
    }

    /** What a profile makes of the fixture served at {@code url}, observed on {@code observedOn}. */
    public static Profiled profile(SourceProfile profile, String url, String name, LocalDate observedOn) {
        return profile.profile(URI.create(url), pages(name), observedOn);
    }

    /** The text of the stored document: its pages joined by a newline, which the offsets of a hint refer to. */
    public static String storedText(List<ExtractedPage> pages) {
        return PageText.join(pages);
    }
}
