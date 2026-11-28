package com.lexvay.rule.source.profile;

import com.lexvay.document.ExtractedPage;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** The text of fetched pages as lines, and what a profile removes from them. */
final class PageText {

    /**
     * Lines that are the page around the text, not the text: navigation, sharing and printing links, site policy links,
     * rendered timestamps and counters, PDF page numbers. A line is furniture only when it is entirely one of these.
     */
    private static final Pattern FURNITURE = Pattern.compile("^(?:skip to (?:main )?content|back to top|top of page|home|search|menu"
            + "|print(?: this page)?|share|contact(?: us)?|site ?map|translate|privacy(?: policy)?|terms of (?:use|service)"
            + "|accessibility|disclaimer|(?:copyright|©).*"
            + "|(?:last (?:updated|modified|revised)|page generated|generated on|printed|retrieved|accessed)\\b.*"
            + "|page \\d+(?: of \\d+)?|-\\s*\\d+\\s*-)$", Pattern.CASE_INSENSITIVE);

    private PageText() {
    }

    /** The pages joined by one newline: the text the offsets of the stored document refer to (D-041). */
    static String join(List<ExtractedPage> pages) {
        return pages.stream().map(ExtractedPage::text).collect(Collectors.joining("\n"));
    }

    /**
     * The lines of the text that are the rule or notice: everything from the first line that matches {@code start}
     * (a page without one is kept from its first line), without the furniture. Blank lines and the white space around
     * lines go.
     */
    static List<String> operativeLines(String text, Pattern start) {
        List<String> lines = Arrays.stream(text.split("\n")).map(String::strip).filter(line -> !line.isEmpty()).toList();
        int first = 0;
        while (first < lines.size() && !start.matcher(lines.get(first)).find()) {
            first++;
        }
        List<String> from = first == lines.size() ? lines : lines.subList(first, lines.size());
        return from.stream().filter(line -> !FURNITURE.matcher(line).matches()).toList();
    }
}
