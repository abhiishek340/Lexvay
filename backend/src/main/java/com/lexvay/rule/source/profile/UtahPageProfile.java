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
 * what it keeps as its version label. The layouts are the ones the synthetic fixtures reproduce (D-577); they are not
 * confirmed against the live pages, which no one has fetched (RG-3b).
 */
abstract class UtahPageProfile implements SourceProfile {

    /** The first line of the text itself: what comes before it is the page's header. */
    protected abstract Pattern start();

    protected abstract List<String> identifiers(List<String> lines);

    /** The source's own label for this version, as it stands, or null. */
    protected abstract String versionKey(URI url, List<String> lines);

    /** What the kind of notice points to; most pages are not notices and point to nothing. */
    protected LegalStatus suggestedStatus(List<String> lines, List<DateHint> hints, LocalDate observedOn) {
        return null;
    }

    @Override
    public final Profiled profile(URI url, List<ExtractedPage> pages, LocalDate observedOn) {
        String stored = PageText.join(pages);
        List<String> lines = PageText.operativeLines(stored, start());
        List<DateHint> hints = DateHints.read(lines, stored);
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
