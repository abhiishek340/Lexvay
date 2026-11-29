package com.lexvay.document;

import java.util.List;

/**
 * One page of extracted text with its offsets in the concatenated document text (D-041). {@code ocrConfidence}
 * (0 to 100) is set exactly when the text was read by OCR. {@code hiddenSpans} are the runs of a PDF text layer that a
 * person looking at the page cannot see (SEC-11); every other page has none.
 */
public record ExtractedPage(int pageNumber, String text, int charStart, int charEnd, TextSource textSource,
                            Double ocrConfidence, List<HiddenSpan> hiddenSpans) {

    public static ExtractedPage textLayer(int pageNumber, String text, int charStart, int charEnd) {
        return new ExtractedPage(pageNumber, text, charStart, charEnd, TextSource.TEXT_LAYER, null, List.of());
    }

    public ExtractedPage {
        if ((textSource == TextSource.OCR) != (ocrConfidence != null)) {
            throw new IllegalArgumentException("A page has an OCR confidence exactly when it was read by OCR");
        }
        hiddenSpans = hiddenSpans == null ? List.of() : List.copyOf(hiddenSpans);
        if (textSource == TextSource.OCR && !hiddenSpans.isEmpty()) {
            throw new IllegalArgumentException("A page read by OCR has no hidden text: OCR reads what is painted");
        }
        if (hiddenSpans.stream().anyMatch(span -> span.charEnd() > text.length())) {
            throw new IllegalArgumentException("A hidden span lies beyond the end of the page text");
        }
    }
}
