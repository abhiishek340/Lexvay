package com.lexvay.rule.source;

import com.lexvay.document.QuoteVerifier;
import com.lexvay.rule.source.profile.DateHint;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Product rule 2 for the dates a source states: a hint is kept only when its quote is found in the stored text, by the
 * same verifier the evidence uses, at the offsets the hint claims. Anything else is dropped and logged (D-578).
 */
final class ObservationHints {

    private static final Logger LOG = LoggerFactory.getLogger(ObservationHints.class);

    private ObservationHints() {
    }

    /** The hints whose quote is in {@code storedText} where they say it is. */
    static List<DateHint> verified(String storedText, List<DateHint> hints) {
        return hints.stream().filter(hint -> {
            Optional<QuoteVerifier.Match> found = QuoteVerifier.find(storedText, hint.quote());
            boolean verified = found.isPresent() && found.get().charStart() == hint.startOffset() && found.get().charEnd() == hint.endOffset()
                    && found.get().exactText().equals(hint.quote());
            if (!verified) {
                LOG.warn("Dropped a {} date hint: its quote is not at {}-{} of the stored text", hint.kind(), hint.startOffset(), hint.endOffset());
            }
            return verified;
        }).toList();
    }
}
