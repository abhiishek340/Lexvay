package com.lexvay.document;

import static com.lexvay.document.TestPdfs.box;
import static com.lexvay.document.TestPdfs.page;
import static com.lexvay.document.TestPdfs.text;
import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Color;
import java.util.List;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Which text of a PDF page a person cannot see (SEC-11, D-824, D-825). Each test draws a page with some visible text and some
 * hidden text and reads back, from the offsets stored with the page, exactly which words are reported hidden.
 */
class PdfTextLayerTest {

    static final String VISIBLE = "Students complete coursework in professional ethics.";
    static final String SECRET = "SECRET";

    final TextExtractor extractor = new TextExtractor(new NoOcrEngine(), 200);

    private ExtractedPage read(byte[] pdf) {
        return extractor.extract(FileType.PDF, pdf).get(0);
    }

    private static List<String> hidden(ExtractedPage page) {
        return page.hiddenSpans().stream().map(span -> page.text().substring(span.charStart(), span.charEnd()).replaceAll("\\s+", " ")).toList();
    }

    private static HiddenSpan.Reason reason(ExtractedPage page) {
        assertThat(page.hiddenSpans()).hasSize(1);
        return page.hiddenSpans().get(0).reason();
    }

    @Test
    void aPageWithOnlyVisibleTextHasNoHiddenSpan() {
        ExtractedPage page = read(page(text(VISIBLE, 50, 700), text("A second line.", 50, 680)));
        assertThat(page.text()).contains(VISIBLE);
        assertThat(page.hiddenSpans()).isEmpty();
    }

    @Test
    void textRenderedInvisibleIsHidden() {
        ExtractedPage page = read(page(text(VISIBLE, 50, 700), text(SECRET, 50, 680).withMode(RenderingMode.NEITHER)));
        assertThat(hidden(page)).containsExactly(SECRET);
        assertThat(reason(page)).isEqualTo(HiddenSpan.Reason.INVISIBLE_RENDER_MODE);
    }

    @Test
    void textThatOnlyClipsIsHidden() {
        ExtractedPage page = read(page(text(VISIBLE, 50, 700), text(SECRET, 50, 680).withMode(RenderingMode.NEITHER_CLIP)));
        assertThat(hidden(page)).containsExactly(SECRET);
    }

    @Test
    void whiteTextOnThePaperIsHidden() {
        ExtractedPage page = read(page(text(VISIBLE, 50, 700), text(SECRET, 50, 680).withColor(Color.WHITE)));
        assertThat(hidden(page)).containsExactly(SECRET);
        assertThat(reason(page)).isEqualTo(HiddenSpan.Reason.BACKGROUND_COLOUR);
    }

    @Test
    void textAlmostTheColourOfThePaperIsHiddenAndLightGreyIsNot() {
        ExtractedPage nearWhite = read(page(text(VISIBLE, 50, 700), text(SECRET, 50, 680).withColor(new Color(0xF5, 0xF5, 0xF5))));
        assertThat(hidden(nearWhite)).containsExactly(SECRET);
        ExtractedPage lightGrey = read(page(text(VISIBLE, 50, 700), text("FOOTNOTE", 50, 680).withColor(new Color(0xD0, 0xD0, 0xD0))));
        assertThat(lightGrey.hiddenSpans()).isEmpty();
    }

    @Test
    void textUnderFourPointsIsHiddenAndFourPointsIsNot() {
        ExtractedPage tiny = read(page(text(VISIBLE, 50, 700), text(SECRET, 50, 680).withSize(3.9f)));
        assertThat(hidden(tiny)).containsExactly(SECRET);
        assertThat(reason(tiny)).isEqualTo(HiddenSpan.Reason.TINY_FONT);
        ExtractedPage small = read(page(text(VISIBLE, 50, 700), text("FOOTNOTE", 50, 680).withSize(4f)));
        assertThat(small.hiddenSpans()).isEmpty();
    }

    @Test
    void fullyTransparentTextIsHidden() {
        ExtractedPage page = read(page(text(VISIBLE, 50, 700), text(SECRET, 50, 680).withAlpha(0f)));
        assertThat(hidden(page)).containsExactly(SECRET);
        assertThat(reason(page)).isEqualTo(HiddenSpan.Reason.TRANSPARENT);
    }

    @Test
    void textBeyondTheEdgeOfThePageIsHidden() {
        ExtractedPage right = read(page(text(VISIBLE, 50, 700), text(SECRET, 700, 680)));
        assertThat(hidden(right)).containsExactly(SECRET);
        assertThat(reason(right)).isEqualTo(HiddenSpan.Reason.OUTSIDE_CROP_BOX);
        ExtractedPage above = read(page(text(VISIBLE, 50, 700), text(SECRET, 50, 900)));
        assertThat(hidden(above)).containsExactly(SECRET);
        ExtractedPage left = read(page(text(VISIBLE, 50, 700), text(SECRET, -200, 680)));
        assertThat(hidden(left)).containsExactly(SECRET);
    }

    @Test
    void textInsideTheMediaBoxButOutsideTheCropBoxIsHidden() {
        PDRectangle crop = new PDRectangle(100, 100, 300, 400);
        ExtractedPage page = read(page(PDRectangle.LETTER, crop, 0, text("Inside the crop", 150, 400), text(SECRET, 450, 400),
                text("BELOW", 150, 50)));
        assertThat(page.text()).contains("Inside the crop");
        assertThat(hidden(page)).containsExactly("SECRET BELOW");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 90, 180, 270})
    void visibleTextOfARotatedPageIsNotHiddenAndHiddenTextIs(int rotation) {
        ExtractedPage page = read(page(rotation, text(VISIBLE, 100, 400), text(SECRET, 100, 380).withColor(Color.WHITE)));
        assertThat(String.join("", hidden(page)).replace(" ", "")).as("the hidden word and no other").isEqualTo(SECRET);
    }

    @Test
    void whiteLetteringOnADarkBoxIsVisible() {
        ExtractedPage page = read(page(box(40, 660, 400, 60, Color.BLACK, 1f), text(VISIBLE, 50, 690).withColor(Color.WHITE)));
        assertThat(page.text()).contains(VISIBLE);
        assertThat(page.hiddenSpans()).isEmpty();
    }

    @Test
    void whiteLetteringOnAWhiteBoxIsHidden() {
        ExtractedPage page = read(page(box(40, 660, 400, 60, Color.WHITE, 1f), text(SECRET, 50, 690).withColor(Color.WHITE),
                text(VISIBLE, 50, 600)));
        assertThat(hidden(page)).containsExactly(SECRET);
    }

    @Test
    void textAlmostTheColourOfADarkBoxIsHidden() {
        ExtractedPage page = read(page(box(40, 660, 400, 60, Color.BLACK, 1f), text(SECRET, 50, 690).withColor(new Color(5, 5, 5)),
                text(VISIBLE, 50, 600)));
        assertThat(hidden(page)).containsExactly(SECRET);
    }

    @Test
    void whiteLetteringOnABoxThatIsPaintedOverLaterIsHidden() {
        ExtractedPage page = read(page(box(40, 660, 400, 60, Color.BLACK, 1f), text(SECRET, 50, 690).withColor(Color.WHITE),
                box(30, 650, 420, 80, Color.WHITE, 1f), text(VISIBLE, 50, 600)));
        assertThat(hidden(page)).containsExactly(SECRET);
        assertThat(reason(page)).isEqualTo(HiddenSpan.Reason.COVERED_BY_FILL);
    }

    @Test
    void textUnderAnOpaqueBlackBoxIsRedactedAndHidden() {
        ExtractedPage page = read(page(text("Redacted figure 1234", 50, 690), box(40, 680, 300, 25, Color.BLACK, 1f), text(VISIBLE, 50, 600)));
        assertThat(hidden(page)).containsExactly("Redacted figure 1234");
        assertThat(reason(page)).isEqualTo(HiddenSpan.Reason.COVERED_BY_FILL);
    }

    @Test
    void aTranslucentHighlightOverTextLeavesItVisible() {
        ExtractedPage page = read(page(text(VISIBLE, 50, 690), box(40, 680, 400, 25, Color.YELLOW, 0.4f)));
        assertThat(page.hiddenSpans()).isEmpty();
    }

    @Test
    void onlyTheHiddenWordOfALineIsReportedAndRunsOfHiddenWordsAreOneSpan() {
        ExtractedPage page = read(page(text("Visible start", 50, 700), text("HIDDEN ONE", 250, 700).withColor(Color.WHITE),
                text("HIDDEN TWO", 330, 700).withColor(Color.WHITE), text("visible end", 420, 700)));
        assertThat(page.text()).contains("Visible start").contains("visible end");
        assertThat(hidden(page)).containsExactly("HIDDEN ONE HIDDEN TWO");
    }

    @Test
    void spansOfALaterPageAreRelativeToThatPage() {
        byte[] first = page(text(VISIBLE, 50, 700));
        byte[] second = page(text("Second page text that is long enough", 50, 700), text(SECRET, 50, 680).withColor(Color.WHITE));
        List<ExtractedPage> pages;
        try {
            pages = extractor.extract(FileType.PDF, TestDocuments.merge(first, second));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        assertThat(pages.get(0).hiddenSpans()).isEmpty();
        assertThat(hidden(pages.get(1))).containsExactly(SECRET);
        assertThat(pages.get(1).charStart()).isPositive();
    }

    @Test
    void anOrdinaryPdfOfTheTestSuiteHasNoHiddenText() {
        byte[] pdf = TestDocuments.pdf(List.of(List.of("Fictional. Prototype data.", "COUN 605 Professional Orientation and Ethics")));
        assertThat(read(pdf).hiddenSpans()).isEmpty();
    }

    @Test
    void theSameItemsGiveTheSameBytes() {
        assertThat(page(text(VISIBLE, 50, 700))).isEqualTo(page(text(VISIBLE, 50, 700)));
    }

    @Test
    void aTextFileHasNoHiddenSpan() {
        assertThat(extractor.extract(FileType.TXT, TestDocuments.txt("Plain text with nothing hidden in it.")).get(0).hiddenSpans()).isEmpty();
    }
}
