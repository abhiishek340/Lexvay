package com.lexvay.catalog;

import com.lexvay.document.DocumentPage;
import com.lexvay.document.QuoteVerifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Product rule 2 for a proposal: no fact without a quote found in the stored text of its page by the same verifier every other
 * quote passes. A candidate whose quote is not found, or whose page does not exist, is dropped and counted; nothing is repaired.
 */
final class ProposalVerifier {

    /** A candidate with the exact text of the page it was found in and the offsets of that text in the page (rule 2). */
    record Verified(Candidate candidate, String exactQuote, int charStart, int charEnd) {
    }

    record Result(List<Verified> verified, int dropped) {
    }

    private ProposalVerifier() {
    }

    static Result verify(List<Candidate> candidates, List<DocumentPage> pages) {
        Map<Integer, String> text = pages.stream().collect(Collectors.toMap(DocumentPage::pageNumber, DocumentPage::text, (a, b) -> a));
        List<Verified> verified = new ArrayList<>();
        int dropped = 0;
        for (Candidate candidate : candidates) {
            var match = QuoteVerifier.find(text.get(candidate.pageNumber()), candidate.quote());
            if (match.isPresent()) {
                verified.add(new Verified(candidate, match.get().exactText(), match.get().charStart(), match.get().charEnd()));
            } else {
                dropped++;
            }
        }
        return new Result(verified, dropped);
    }
}
