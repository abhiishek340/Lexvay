package com.lexvay.catalog;

import com.lexvay.document.Document;
import com.lexvay.document.DocumentKind;
import com.lexvay.document.DocumentPage;
import com.lexvay.document.ExtractedPage;
import com.lexvay.document.FileType;
import com.lexvay.document.NoOcrEngine;
import com.lexvay.document.TextExtractor;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** The synthetic catalog pages of {@code src/test/resources/catalog}, read the way an upload is. Each opens with "SYNTHETIC FIXTURE". */
public final class CatalogFixtures {

    public static final String SYNTHETIC = "SYNTHETIC FIXTURE: not the text of any university catalog";

    private static final TextExtractor EXTRACTOR = new TextExtractor(new NoOcrEngine(), 200, TextExtractor.DEFAULT_PDF_MEMORY);

    private CatalogFixtures() {
    }

    public static byte[] bytes(String name) {
        try (InputStream in = CatalogFixtures.class.getResourceAsStream("/catalog/" + name)) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The extracted pages of a fixture, as stored for a document of that name. */
    public static List<DocumentPage> pages(String name) {
        UUID documentId = UUID.randomUUID();
        return pages(documentId, EXTRACTOR.extract(FileType.fromFilename(name), bytes(name)));
    }

    public static List<DocumentPage> pagesOf(String text) {
        return pages(UUID.randomUUID(), EXTRACTOR.extract(FileType.TXT, text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    private static List<DocumentPage> pages(UUID documentId, List<ExtractedPage> extracted) {
        return extracted.stream().map(p -> new DocumentPage(UUID.randomUUID(), documentId, p.pageNumber(), p.text(), p.charStart(),
                p.charEnd(), p.textSource(), p.ocrConfidence())).toList();
    }

    public static Document document(DocumentKind kind) {
        return new Document(UUID.randomUUID(), UUID.randomUUID(), null, "catalog.html", "0".repeat(64), "key", kind, OffsetDateTime.now(), null);
    }
}
