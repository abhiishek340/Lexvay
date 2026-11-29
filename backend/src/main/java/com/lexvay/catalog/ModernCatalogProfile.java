package com.lexvay.catalog;

import com.lexvay.document.Document;
import com.lexvay.document.DocumentKind;
import com.lexvay.document.DocumentPage;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/**
 * The layout of a modern web catalog and of the degree plans and handbooks that follow it: a requirements table of code,
 * title and credits, "choose n of the following" blocks, course headings with a description, and sentences about the
 * degree's credits and the hours of the practicum and the internship (D-607). The label {@value #NAME} is stored with
 * every proposal; a change to what it reads is a new label, so the earlier proposals are not rewritten (rule 5).
 */
@Component
public class ModernCatalogProfile implements CatalogProfile {

    static final String NAME = "modern-catalog-2";

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public boolean handles(Document document) {
        return document.kind() == DocumentKind.DEGREE_PLAN || document.kind() == DocumentKind.HANDBOOK;
    }

    /** What a page states twice, in the same words or in others, is proposed once, from where it is first stated on that page. */
    @Override
    public List<Candidate> profile(List<DocumentPage> pages) {
        Map<List<Object>, Candidate> candidates = new LinkedHashMap<>();
        for (DocumentPage page : pages) {
            Stream.concat(CatalogReader.read(page.pageNumber(), page.text()).stream(), ProgramStatements.read(page.pageNumber(), page.text()).stream())
                    .forEach(c -> candidates.putIfAbsent(List.of(c.kind(), c.payload(), c.pageNumber()), c));
        }
        return List.copyOf(candidates.values());
    }
}
