package com.lexvay.document;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.zip.ZipInputStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

/**
 * Limits on what an uploaded file may expand to (D-095). The multipart size limit bounds the bytes that are
 * sent; these bound the work done on them. A DOCX is a ZIP archive, so it is inflated here, counting the bytes
 * that actually come out rather than trusting the sizes the archive declares. A PDF's page count is checked twice, at
 * upload (no work is queued for a file the pipeline would refuse) and again when its text is extracted.
 */
public final class ContentLimits {

    public static final long MAX_DOCX_UNCOMPRESSED_BYTES = 50L * 1024 * 1024;
    public static final int MAX_DOCX_EXPANSION_RATIO = 100;
    public static final int MAX_PDF_PAGES = 500;
    /**
     * The most pixels one image of a page to be recognised may declare (SEC-4). A scan at 600 dpi is about 34 million; a
     * few hundred bytes of PDF can declare an image of billions, which the renderer allocates before it reads a pixel.
     */
    public static final long MAX_PDF_IMAGE_PIXELS = 100_000_000L;

    private ContentLimits() {
    }

    /** Thrown when a file is within the upload size limit but expands beyond what the pipeline accepts. */
    public static final class ContentLimitException extends IllegalArgumentException {
        ContentLimitException(String message) {
            super(message);
        }
    }

    public static void requireSafeDocx(byte[] docx) {
        requireSafeDocx(docx, MAX_DOCX_UNCOMPRESSED_BYTES, MAX_DOCX_EXPANSION_RATIO);
    }

    /**
     * Rejects an archive that inflates to more than {@code maxUncompressedBytes} in total, or to more than
     * {@code maxRatio} times its own size. Inflation stops at the first byte past the limit, so a bomb costs
     * at most that many bytes of work. An archive that cannot be read at all is left to the parser, which
     * reports it as unparsable.
     */
    static void requireSafeDocx(byte[] docx, long maxUncompressedBytes, int maxRatio) {
        long ratioLimit = (long) maxRatio * docx.length;
        long limit = Math.min(maxUncompressedBytes, ratioLimit);
        byte[] buffer = new byte[16 * 1024];
        long total = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            while (zip.getNextEntry() != null) {
                for (int read = zip.read(buffer); read > 0; read = zip.read(buffer)) {
                    total += read;
                    if (total > limit) {
                        throw total > maxUncompressedBytes
                                ? new ContentLimitException("DOCX expands to more than " + maxUncompressedBytes / (1024 * 1024) + " MB")
                                : new ContentLimitException("DOCX expands to more than " + maxRatio + " times its size");
                    }
                }
            }
        } catch (IOException unreadable) {
            // Not a readable archive: the parser fails it with a clearer message.
        }
    }

    public static void requirePdfPages(int pages) {
        if (pages > MAX_PDF_PAGES) {
            throw new ContentLimitException("PDF has " + pages + " pages; the limit is " + MAX_PDF_PAGES);
        }
    }

    /**
     * Rejects, at upload, a PDF with more than {@link #MAX_PDF_PAGES} pages. Only the document structure is read, and
     * the stream cache lives in temporary files, so the bytes already held by the caller are not copied into the heap
     * a second time. A file that cannot be read as a PDF is left to ingest, which reports it as unparsable.
     */
    public static void requirePdfPages(byte[] pdf) {
        int pages;
        try (PDDocument document = Loader.loadPDF(pdf, "", null, null, IOUtils.createTempFileOnlyStreamCache())) {
            pages = document.getNumberOfPages();
        } catch (IOException | RuntimeException unreadable) {
            return;
        }
        requirePdfPages(pages);
    }

    /**
     * Rejects a page that declares an image of more than {@link #MAX_PDF_IMAGE_PIXELS} pixels, among its own images or those
     * of the forms it draws. Only the declared size is read, so the check costs nothing like the rendering it guards.
     */
    public static void requirePdfImagePixels(PDPage page, int pageNumber) throws IOException {
        requireImagePixels(page.getResources(), pageNumber, Collections.newSetFromMap(new IdentityHashMap<>()));
    }

    private static void requireImagePixels(PDResources resources, int pageNumber, Set<COSBase> visitedForms) throws IOException {
        if (resources == null) {
            return;
        }
        for (COSName name : resources.getXObjectNames()) {
            PDXObject object = resources.getXObject(name);
            if (object instanceof PDImageXObject image) {
                long pixels = (long) image.getWidth() * image.getHeight();
                if (pixels > MAX_PDF_IMAGE_PIXELS) {
                    throw new ContentLimitException("Page " + pageNumber + " of the PDF holds an image of " + image.getWidth() + " by "
                            + image.getHeight() + " pixels; the limit is " + MAX_PDF_IMAGE_PIXELS / 1_000_000 + " million pixels");
                }
            } else if (object instanceof PDFormXObject form && visitedForms.add(form.getCOSObject())) {
                requireImagePixels(form.getResources(), pageNumber, visitedForms);
            }
        }
    }
}
