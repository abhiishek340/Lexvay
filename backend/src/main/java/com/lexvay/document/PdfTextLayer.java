package com.lexvay.document;

import java.io.IOException;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingColor;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingColorN;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingColorSpace;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingDeviceCMYKColor;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingDeviceGrayColor;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingDeviceRGBColor;
import org.apache.pdfbox.contentstream.operator.color.SetStrokingColor;
import org.apache.pdfbox.contentstream.operator.color.SetStrokingColorN;
import org.apache.pdfbox.contentstream.operator.color.SetStrokingColorSpace;
import org.apache.pdfbox.contentstream.operator.color.SetStrokingDeviceCMYKColor;
import org.apache.pdfbox.contentstream.operator.color.SetStrokingDeviceGrayColor;
import org.apache.pdfbox.contentstream.operator.color.SetStrokingDeviceRGBColor;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.state.PDGraphicsState;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.apache.pdfbox.util.Matrix;

/**
 * The text of one PDF page and the runs of it a person cannot see (SEC-11, D-824, D-825). It reads what {@link PDFTextStripper}
 * reads, and in the same pass records for each glyph how it is painted. A glyph is hidden when, in this order:
 * <ol>
 *   <li>its text render mode paints nothing (mode 3, or 7, which only clips);</li>
 *   <li>everything it paints is fully transparent;</li>
 *   <li>its effective font size is under {@value #MIN_VISIBLE_POINTS} points;</li>
 *   <li>it lies wholly outside the page's crop box;</li>
 *   <li>an opaque filled rectangle is drawn over it after it ({@link PageFills});</li>
 *   <li>every colour it paints with is within {@value #NEAR_BACKGROUND} (of 255) in each channel of what it is drawn on: the
 *       last opaque filled rectangle before it that contains it, else white paper.</li>
 * </ol>
 * A space is never hidden by itself. A colour that is not a plain device colour is unknown and never counts as near. The
 * tests err towards reporting text as visible only where reporting it hidden would be wrong for ordinary documents (a dark
 * banner with white lettering is read as visible); white lettering over a photograph is reported hidden, which can only cost an
 * AMBIGUOUS (rule 4).
 *
 * <p>One instance reads one page; offsets are into the text as {@link TextExtractor} stores it.
 */
final class PdfTextLayer extends PDFTextStripper {

    static final float MIN_VISIBLE_POINTS = 4f;
    static final int NEAR_BACKGROUND = 12;
    static final int PAPER = 0xFFFFFF;
    private static final double TRANSPARENT = 0.05;
    /** The glyph's reference point, as a share of its font size above the baseline: about the middle of a lower-case letter. */
    private static final float MID_LETTER = 0.3f;

    /** The text of the page as stored, and what in it is hidden, merged where runs touch. */
    record Page(String text, List<HiddenSpan> hidden) {
    }

    /** How a glyph is painted; {@code paints} is null when a colour it paints with is not a plain device colour. */
    private record Glyph(boolean paintsNothing, boolean transparent, List<Integer> paints, float x, float y, long order) {
    }

    private final StringWriter output = new StringWriter();
    private final Map<TextPosition, Glyph> glyphs = new IdentityHashMap<>();
    private final List<HiddenSpan> spans = new ArrayList<>();
    private final PageFills fills;

    private PdfTextLayer() throws IOException {
        setLineSeparator("\n");
        fills = new PageFills(this);
        addOperator(new SetNonStrokingColor(this));
        addOperator(new SetNonStrokingColorN(this));
        addOperator(new SetNonStrokingColorSpace(this));
        addOperator(new SetNonStrokingDeviceCMYKColor(this));
        addOperator(new SetNonStrokingDeviceGrayColor(this));
        addOperator(new SetNonStrokingDeviceRGBColor(this));
        addOperator(new SetStrokingColor(this));
        addOperator(new SetStrokingColorN(this));
        addOperator(new SetStrokingColorSpace(this));
        addOperator(new SetStrokingDeviceCMYKColor(this));
        addOperator(new SetStrokingDeviceGrayColor(this));
        addOperator(new SetStrokingDeviceRGBColor(this));
    }

    /** The text of a page (numbered from 1) and its hidden runs. */
    static Page read(PDDocument document, int pageNumber) throws IOException {
        PdfTextLayer layer = new PdfTextLayer();
        layer.setStartPage(pageNumber);
        layer.setEndPage(pageNumber);
        layer.writeText(document, layer.output);
        return layer.page();
    }

    private Page page() {
        String text = TextExtractor.normalize(output.toString());
        List<HiddenSpan> merged = new ArrayList<>();
        for (HiddenSpan span : spans) {
            int end = Math.min(span.charEnd(), text.length());
            if (end <= span.charStart()) {
                continue;
            }
            HiddenSpan last = merged.isEmpty() ? null : merged.get(merged.size() - 1);
            if (last != null && last.reason() == span.reason() && text.substring(last.charEnd(), span.charStart()).isBlank()) {
                merged.set(merged.size() - 1, new HiddenSpan(last.charStart(), end, last.reason()));
            } else {
                merged.add(new HiddenSpan(span.charStart(), end, span.reason()));
            }
        }
        return new Page(text, List.copyOf(merged));
    }

    @Override
    protected void processTextPosition(TextPosition text) {
        PDGraphicsState state = getGraphicsState();
        RenderingMode mode = state.getTextState().getRenderingMode();
        List<Integer> paints = new ArrayList<>();
        boolean known = true;
        boolean transparent = true;
        if (mode.isFill()) {
            Optional<Integer> rgb = rgb(state.getNonStrokingColor());
            rgb.ifPresent(paints::add);
            known &= rgb.isPresent();
            transparent &= state.getNonStrokeAlphaConstant() < TRANSPARENT;
        }
        if (mode.isStroke()) {
            Optional<Integer> rgb = rgb(state.getStrokingColor());
            rgb.ifPresent(paints::add);
            known &= rgb.isPresent();
            transparent &= state.getAlphaConstant() < TRANSPARENT;
        }
        Matrix position = text.getTextMatrix();
        glyphs.put(text, new Glyph(!mode.isFill() && !mode.isStroke(), (mode.isFill() || mode.isStroke()) && transparent,
                known ? paints : null, position.getTranslateX(), position.getTranslateY() + MID_LETTER * text.getFontSizeInPt(),
                fills.tick()));
        super.processTextPosition(text);
    }

    /**
     * Writes the word and records which of its characters are hidden. When the stripper has changed the length of the word (a
     * ligature or presentation form expanded) a character cannot be matched to its glyph, so one hidden glyph hides the word.
     */
    @Override
    protected void writeString(String text, List<TextPosition> positions) throws IOException {
        String written = text.replace('\r', '\n');
        int start = output.getBuffer().length();
        boolean aligned = positions.stream().mapToInt(p -> p.getUnicode().length()).sum() == written.length();
        int cursor = start;
        HiddenSpan.Reason wordReason = null;
        for (TextPosition position : positions) {
            int length = position.getUnicode().length();
            Optional<HiddenSpan.Reason> reason = position.getUnicode().isBlank() ? Optional.empty() : hiddenReason(position);
            if (reason.isPresent() && aligned) {
                spans.add(new HiddenSpan(cursor, cursor + length, reason.get()));
            } else if (reason.isPresent() && wordReason == null) {
                wordReason = reason.get();
            }
            cursor += length;
        }
        if (wordReason != null) {
            spans.add(new HiddenSpan(start, start + written.length(), wordReason));
        }
        super.writeString(written, positions);
    }

    private Optional<HiddenSpan.Reason> hiddenReason(TextPosition position) {
        Glyph glyph = glyphs.get(position);
        if (glyph == null) {
            return Optional.empty();
        }
        if (glyph.paintsNothing()) {
            return Optional.of(HiddenSpan.Reason.INVISIBLE_RENDER_MODE);
        }
        if (glyph.transparent()) {
            return Optional.of(HiddenSpan.Reason.TRANSPARENT);
        }
        if (position.getFontSizeInPt() < MIN_VISIBLE_POINTS) {
            return Optional.of(HiddenSpan.Reason.TINY_FONT);
        }
        if (outsideCropBox(position)) {
            return Optional.of(HiddenSpan.Reason.OUTSIDE_CROP_BOX);
        }
        if (fills.paintedOver(glyph.x(), glyph.y(), glyph.order())) {
            return Optional.of(HiddenSpan.Reason.COVERED_BY_FILL);
        }
        if (glyph.paints() != null && !glyph.paints().isEmpty()) {
            int background = fills.backgroundAt(glyph.x(), glyph.y(), glyph.order());
            if (glyph.paints().stream().allMatch(paint -> near(paint, background))) {
                return Optional.of(HiddenSpan.Reason.BACKGROUND_COLOUR);
            }
        }
        return Optional.empty();
    }

    /** The glyph lies wholly beyond one edge of the page as displayed (rotation applied, origin at the top left). */
    private static boolean outsideCropBox(TextPosition position) {
        boolean turned = position.getRotation() == 90 || position.getRotation() == 270;
        float width = turned ? position.getPageHeight() : position.getPageWidth();
        float height = turned ? position.getPageWidth() : position.getPageHeight();
        float x = position.getX();
        float y = position.getY();
        return x + Math.abs(position.getWidth()) <= 0 || x >= width || y <= 0 || y - Math.abs(position.getHeight()) >= height;
    }

    static boolean near(int first, int second) {
        for (int shift = 0; shift <= 16; shift += 8) {
            if (Math.abs(((first >> shift) & 0xFF) - ((second >> shift) & 0xFF)) > NEAR_BACKGROUND) {
                return false;
            }
        }
        return true;
    }

    /** The colour as 0xRRGGBB, or empty when it is not a plain device colour (a pattern, a shading) and cannot be judged. */
    static Optional<Integer> rgb(PDColor color) {
        try {
            return color.getColorSpace().getName().equals("Pattern") ? Optional.empty() : Optional.of(color.toRGB() & 0xFFFFFF);
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }
}
