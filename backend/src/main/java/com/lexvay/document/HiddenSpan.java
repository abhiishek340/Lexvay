package com.lexvay.document;

/**
 * A run of a PDF page's stored text that a person looking at the page cannot see (SEC-11, D-824): a half-open range of the
 * page's text and the first test that found it hidden. The tests are the conservative ones of {@link PdfTextLayer}.
 */
public record HiddenSpan(int charStart, int charEnd, Reason reason) {

    public enum Reason {
        /** Text render mode 3 or 7: the glyphs are never painted. */
        INVISIBLE_RENDER_MODE,
        /** The fill is fully transparent. */
        TRANSPARENT,
        /** The glyph's colour is within a small distance of the background it is drawn on. */
        BACKGROUND_COLOUR,
        /** An opaque filled rectangle is drawn over the glyph after it. */
        COVERED_BY_FILL,
        /** A font size under {@link PdfTextLayer#MIN_VISIBLE_POINTS} points. */
        TINY_FONT,
        /** The glyph lies wholly outside the page's crop box. */
        OUTSIDE_CROP_BOX
    }

    public HiddenSpan {
        if (charStart < 0 || charEnd <= charStart) {
            throw new IllegalArgumentException("A hidden span is a non-empty range of the page text");
        }
    }

    public boolean overlaps(int start, int end) {
        return charStart < end && start < charEnd;
    }
}
