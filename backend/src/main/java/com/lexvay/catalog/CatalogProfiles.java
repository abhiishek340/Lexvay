package com.lexvay.catalog;

import com.lexvay.document.Document;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/** Picks the profile that handles a document: the first, in the fixed order of the list, that says it does (D-606). */
@Component
public class CatalogProfiles {

    private final List<CatalogProfile> inOrder;

    public CatalogProfiles(ModernCatalogProfile modern) {
        this.inOrder = List.of(modern);
    }

    /** @throws IllegalArgumentException (HTTP 400) when no profile reads this kind of document */
    public CatalogProfile select(Document document) {
        return inOrder.stream().filter(profile -> profile.handles(document)).findFirst().orElseThrow(() -> new IllegalArgumentException(
                "Only a degree plan or a handbook can be read for academic facts, not a "
                        + document.kind().name().toLowerCase(Locale.ROOT).replace('_', ' ')));
    }
}
