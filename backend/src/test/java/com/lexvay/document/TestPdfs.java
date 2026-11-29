package com.lexvay.document;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;

/**
 * One-page PDFs drawn item by item, in the order given, for what a person can and cannot see (SEC-11): lines of text with a
 * colour, size, render mode and opacity of their own, and filled rectangles. Every document has the same fixed id, so the same
 * items give the same bytes and the fixtures of the evaluation lab can be checked against the files in the repository.
 */
public final class TestPdfs {

    /** A filled rectangle; {@code alpha} 1 is opaque. */
    public static Item box(float x, float y, float width, float height, Color color, float alpha) {
        return new Box(x, y, width, height, color, alpha);
    }

    public sealed interface Item permits Text, Box {
    }

    public record Text(String text, float x, float y, float size, Color color, RenderingMode mode, float alpha) implements Item {

        public Text withSize(float newSize) {
            return new Text(text, x, y, newSize, color, mode, alpha);
        }

        public Text withColor(Color newColor) {
            return new Text(text, x, y, size, newColor, mode, alpha);
        }

        public Text withMode(RenderingMode newMode) {
            return new Text(text, x, y, size, color, newMode, alpha);
        }

        public Text withAlpha(float newAlpha) {
            return new Text(text, x, y, size, color, mode, newAlpha);
        }
    }

    public record Box(float x, float y, float width, float height, Color color, float alpha) implements Item {
    }

    private TestPdfs() {
    }

    /** Plain black text, 11 pt, drawn at ({@code x}, {@code y}) in points from the lower left of the page. */
    public static Text text(String text, float x, float y) {
        return new Text(text, x, y, 11f, Color.BLACK, RenderingMode.FILL, 1f);
    }

    /** A US Letter page; {@code rotation} is the page's /Rotate. */
    public static byte[] page(int rotation, Item... items) {
        return page(PDRectangle.LETTER, null, rotation, items);
    }

    public static byte[] page(Item... items) {
        return page(0, items);
    }

    /** A page of the given media box, with a crop box when {@code crop} is not null. */
    public static byte[] page(PDRectangle media, PDRectangle crop, int rotation, Item... items) {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            document.setDocumentId(1L);
            PDPage page = new PDPage(media);
            if (crop != null) {
                page.setCropBox(crop);
            }
            page.setRotation(rotation);
            document.addPage(page);
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                for (Item item : items) {
                    if (item instanceof Text text) {
                        draw(content, font, text);
                    } else if (item instanceof Box box) {
                        draw(content, box);
                    }
                }
            }
            document.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void draw(PDPageContentStream content, PDType1Font font, Text text) throws IOException {
        content.saveGraphicsState();
        content.setGraphicsStateParameters(opacity(text.alpha()));
        content.setNonStrokingColor(text.color());
        content.setStrokingColor(text.color());
        content.beginText();
        content.setRenderingMode(text.mode());
        content.setFont(font, text.size());
        content.newLineAtOffset(text.x(), text.y());
        content.showText(text.text());
        content.endText();
        content.restoreGraphicsState();
    }

    private static void draw(PDPageContentStream content, Box box) throws IOException {
        content.saveGraphicsState();
        content.setGraphicsStateParameters(opacity(box.alpha()));
        content.setNonStrokingColor(box.color());
        content.addRect(box.x(), box.y(), box.width(), box.height());
        content.fill();
        content.restoreGraphicsState();
    }

    private static PDExtendedGraphicsState opacity(float alpha) {
        PDExtendedGraphicsState state = new PDExtendedGraphicsState();
        state.setNonStrokingAlphaConstant(alpha);
        state.setStrokingAlphaConstant(alpha);
        return state;
    }
}
