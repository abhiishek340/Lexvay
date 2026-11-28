package com.lexvay.catalog;

import com.lexvay.document.Document;
import com.lexvay.document.DocumentPage;
import java.util.List;

/**
 * Knows how one kind of catalog document is laid out and reads the academic facts it states (AC-3, D-606). It mirrors RG-3's
 * {@code SourceProfile}: a name that is stored with what it produced, a decision whether it handles the input, and a reading
 * of the stored pages. It is deterministic: no model, and no arithmetic on what it reads (product rule 3).
 */
public interface CatalogProfile {

    /** The label stored with every proposal this profile made; a new reading of the same layout gets a new label. */
    String name();

    boolean handles(Document document);

    /** The candidates of every page, in page order. Each carries the exact text it was read from. */
    List<Candidate> profile(List<DocumentPage> pages);
}
