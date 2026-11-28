package com.lexvay.rule.source;

import com.lexvay.rule.LegalStatus;
import com.lexvay.rule.source.profile.HintKind;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * "Dates proposed by the source text": what one observation of a source stated about when its text applies, for a
 * reviewer to accept or ignore. {@code queued} is false for the observation that made the draft and true for a change
 * kept behind it (its {@code checkId} is that of the queued observation). Nothing here is applied: a reviewer records
 * dates, with their basis, through {@code POST /rule-versions/{id}/status} (D-578).
 *
 * @param versionKey      the source's own version label for the observed text, as written; null when it gave none
 * @param suggestedStatus the status the kind of notice points to; null when it points to none
 */
public record DatesProposed(UUID checkId, boolean queued, OffsetDateTime observedAt, String versionKey,
                            LegalStatus suggestedStatus, List<ProposedDate> dates) {

    /**
     * One date with the exact words it was read from and their place in the stored document of the observation.
     * {@code datesBasis} is the quote and the address, ready to be recorded as the basis of the dates if a reviewer accepts them.
     */
    public record ProposedDate(HintKind kind, LocalDate date, String quote, int startOffset, int endOffset, String datesBasis) {
    }
}
