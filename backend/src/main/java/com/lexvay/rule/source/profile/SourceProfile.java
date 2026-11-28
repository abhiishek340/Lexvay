package com.lexvay.rule.source.profile;

import com.lexvay.document.ExtractedPage;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;

/**
 * Knows how one publisher lays out its pages (RG-3, D-577). A profile separates the operative text from the page's
 * furniture, so that a changed navigation bar or footer is not a change of the rule, and reads out the identifiers,
 * the source's own version label and the dates the text states. It reads words on the page only; it never reads a date
 * from an address or a file name and never from the day the page was fetched.
 */
public interface SourceProfile {

    /** The label stored with a baseline made by this profile; a new reading of the same page layout gets a new label (D-577). */
    String name();

    /** Whether the address is one this profile knows. Decided by host and path alone. */
    boolean handles(URI url);

    /**
     * @param url        the address of the source
     * @param pages      the extracted pages of what the server sent
     * @param observedOn the day the page was observed, which decides whether a notice of an effective date is already in effect
     */
    Profiled profile(URI url, List<ExtractedPage> pages, LocalDate observedOn);
}
