package com.lexvay.rule.source.profile;

import com.lexvay.document.ExtractedPage;
import com.lexvay.rule.LegalStatus;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * What the Utah profiles share: the text from the first line of the rule or notice on, without the furniture; the
 * identifiers and the dates the words state. A subclass says where its page's text begins, which numbers it cites and
 * what it keeps as its version label. The layouts are those of the pages read on 2026-11-28, which the synthetic
 * fixtures reproduce with invented words (D-577, D-721); what was not read is named in docs/real-data/RG-3b-utah-sources.md.
 */
abstract class UtahPageProfile implements SourceProfile {

    /** The first line of the text itself: what comes before it is the page's header. */
    protected abstract Pattern start();

    protected abstract List<String> identifiers(List<String> lines);

    /** The line where the page's text stops and something else begins, such as the next filing of an excerpt; null when nothing follows. */
    protected Pattern end() {
        return null;
    }

    /** The lines in which a date is a date of this text: all of them, unless a layout carries other dates in its body. */
    protected List<String> hintLines(List<String> lines) {
        return lines;
    }

    /** The source's own label for this version, as it stands, or null. */
    protected abstract String versionKey(URI url, List<String> lines);

    /** What the kind of notice points to; most pages are not notices and point to nothing. */
    protected LegalStatus suggestedStatus(List<String> lines, List<DateHint> hints, LocalDate observedOn) {
        return null;
    }

    @Override
    public final Profiled profile(URI url, List<ExtractedPage> pages, LocalDate observedOn) {
        String stored = PageText.join(pages);
        List<String> lines = PageText.operativeLines(stored, start(), end());
        List<DateHint> hints = DateHints.read(hintLines(lines), stored);
        return new Profiled(String.join("\n", lines), identifiers(lines), versionKey(url, lines), hints,
                suggestedStatus(lines, hints, observedOn));
    }

    protected static String host(URI url) {
        return url.getHost() == null ? "" : url.getHost().toLowerCase(Locale.ROOT);
    }

    /** The path in lower case, with {@code ./} and {@code ../} resolved. */
    protected static String path(URI url) {
        String path = url.normalize().getPath();
        return path == null ? "" : path.toLowerCase(Locale.ROOT);
    }
}
