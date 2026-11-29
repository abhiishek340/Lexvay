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
            + "|print(?: this page)?|share|contact(?: us)?|site ?map|privacy(?: policy)?|terms of (?:use|service)"
            + "|accessibility|disclaimer|(?:copyright|©).*"
            + "|(?:last (?:updated|modified|revised)|page generated|generated on|printed|retrieved|accessed)\\b.*"
            + "|page \\d+(?: of \\d+)?|-\\s*\\d+\\s*-"
            // le.utah.gov: the links to the neighbouring sections and the download options, above and below a section.
            + "|<<\\s*previous section\\b.*|next section\\b.*>>|download options\\b.*"
            // commerce.utah.gov: the translation widget and its arrows.
            + "|translate\\s*»?|[<>‹›«»]"
            // The running head of a page of the State Bulletin: the section name, the page number, the issue.
            + "|notices of proposed rules|(?:\\d+\\s+)?utah state bulletin,\\s.*)$", Pattern.CASE_INSENSITIVE);

    private PageText() {
    }

    /** The pages joined by one newline: the text the offsets of the stored document refer to (D-041). */
    static String join(List<ExtractedPage> pages) {
        return pages.stream().map(ExtractedPage::text).collect(Collectors.joining("\n"));
    }

    /**
     * The lines of the text that are the rule or notice: everything from the first line that matches {@code start}
     * (a page without one is kept from its first line) up to, not including, the next line that matches {@code end}
     * (the start of whatever else the page carries, such as the next filing of a bulletin excerpt; {@code null} for none),
     * without the furniture. Blank lines and the white space around lines go.
     */
    static List<String> operativeLines(String text, Pattern start, Pattern end) {
        List<String> lines = Arrays.stream(text.split("\n")).map(String::strip).filter(line -> !line.isEmpty()).toList();
        int first = 0;
        while (first < lines.size() && !start.matcher(lines.get(first)).find()) {
            first++;
        }
        int from = first == lines.size() ? 0 : first;
        int to = end == null ? lines.size() : from + 1;
        while (end != null && to < lines.size() && !end.matcher(lines.get(to)).find()) {
            to++;
        }
        return lines.subList(from, Math.max(from, Math.min(to, lines.size()))).stream().filter(line -> !FURNITURE.matcher(line).matches()).toList();
    }
}
