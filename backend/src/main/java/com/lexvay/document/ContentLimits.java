package com.lexvay.document;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;
import java.util.zip.ZipInputStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.io.MemoryUsageSetting;
import org.apache.pdfbox.io.RandomAccessStreamCache;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.springframework.util.unit.DataSize;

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
     * Where PDFBox keeps the streams it copies while it reads a PDF (SEC-14): in memory up to a quarter of {@code max}, then in
     * temporary files, and a PDF that needs more than {@code max} in all fails to load instead of filling the heap and the disk.
     * One setting, {@code lexvay.pdf.max-memory}, gives both bounds. It bounds the copies PDFBox makes, not the decoded size of
     * a stream, which {@link #requireBoundedPdfStreams} does.
     */
    public static RandomAccessStreamCache.StreamCacheCreateFunction pdfStreamCache(DataSize max) {
        return MemoryUsageSetting.setupMixed(max.toBytes() / 4, max.toBytes()).streamCache;
    }

    /**
     * Rejects, at upload, a PDF with more than {@link #MAX_PDF_PAGES} pages. Only the document structure is read, and
     * the stream cache is bounded and mostly in temporary files, so the bytes already held by the caller are not copied into
     * the heap a second time. A file that cannot be read as a PDF is left to ingest, which reports it as unparsable.
     */
    public static void requirePdfPages(byte[] pdf, RandomAccessStreamCache.StreamCacheCreateFunction streamCache) {
        int pages;
        try (PDDocument document = Loader.loadPDF(pdf, "", null, null, streamCache)) {
            pages = document.getNumberOfPages();
        } catch (IOException | RuntimeException unreadable) {
            return;
        }
        requirePdfPages(pages);
    }

    /**
     * Rejects a PDF with a compressed stream that expands to more than a quarter of {@code max}, or streams that expand to more
     * than {@code max} together (SEC-14). PDFBox decodes an object stream, a cross-reference stream or a font into memory
     * whole, whatever it expands to, and a few kilobytes of Flate expand to gigabytes: on a 512 MB heap an object stream of
     * 1.2 MB that expands to 1.2 GB ended in an out-of-memory error with PDFBox's own memory setting in force, because that
     * setting bounds the copies it makes and not the decoded size. Each Flate stream is inflated here into nothing, counting
     * what comes out, and inflation stops at the first byte past the limit. Image streams are left out: they are only decoded to
     * be recognised, after {@link #requirePdfImagePixels} has looked at their declared size. A stream whose first filter is not
     * Flate (ASCII-85, LZW, run length) is not inflated here, so no limit of this kind covers it.
     */
    public static void requireBoundedPdfStreams(byte[] pdf, DataSize max) {
        long perStream = max.toBytes() / 4;
        long budget = max.toBytes();
        String text = new String(pdf, StandardCharsets.ISO_8859_1);
        Inflater inflater = new Inflater();
        byte[] sink = new byte[64 * 1024];
        try {
            for (int at = text.indexOf("stream"); at >= 0; at = text.indexOf("stream", at + "stream".length())) {
                int start = dataStart(text, at);
                if (start < 0 || isImage(text, at) || !looksLikeZlib(pdf, start)) {
                    continue;
                }
                long expanded = inflateCounting(inflater, pdf, start, sink, perStream);
                if (expanded > perStream) {
                    throw new ContentLimitException("A stream of the PDF expands to more than " + perStream / (1024 * 1024)
                            + " MB; the limit is a quarter of lexvay.pdf.max-memory");
                }
                budget -= expanded;
                if (budget < 0) {
                    throw new ContentLimitException("The streams of the PDF expand to more than " + max.toMegabytes() + " MB together");
                }
            }
        } finally {
            inflater.end();
        }
    }

    /** Where the data of the stream that the keyword at {@code at} opens begins; negative for {@code endstream} and for text that is no stream. */
    private static int dataStart(String text, int at) {
        if (text.startsWith("end", Math.max(0, at - 3)) && at >= 3) {
            return -1;
        }
        int next = at + "stream".length();
        if (text.startsWith("\r\n", next)) {
            return next + 2;
        }
        return next < text.length() && (text.charAt(next) == '\n' || text.charAt(next) == '\r') ? next + 1 : -1;
    }

    /** Whether the dictionary before the keyword at {@code at}, back to its {@code obj}, says the stream is an image. */
    private static boolean isImage(String text, int at) {
        int obj = text.lastIndexOf("obj", at);
        return text.substring(Math.max(Math.max(0, at - 4096), obj), at).contains("/Image");
    }

    private static boolean looksLikeZlib(byte[] pdf, int start) {
        if (start + 1 >= pdf.length) {
            return false;
        }
        int cmf = pdf[start] & 0xFF;
        int flg = pdf[start + 1] & 0xFF;
        return (cmf & 0x0F) == 8 && (cmf * 256 + flg) % 31 == 0;
    }

    /** The bytes the zlib data at {@code start} expands to, counted up to one past {@code limit}; what came out before it turned out not to be zlib. */
    private static long inflateCounting(Inflater inflater, byte[] pdf, int start, byte[] sink, long limit) {
        inflater.reset();
        inflater.setInput(pdf, start, pdf.length - start);
        long total = 0;
        try {
            while (!inflater.finished() && total <= limit) {
                int count = inflater.inflate(sink);
                if (count == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                    break;
                }
                total += count;
            }
        } catch (DataFormatException notZlib) {
            return total;
        }
        return total;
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
