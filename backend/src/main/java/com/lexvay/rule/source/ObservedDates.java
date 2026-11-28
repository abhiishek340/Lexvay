package com.lexvay.rule.source;

import com.lexvay.rule.LegalStatus;
import com.lexvay.rule.source.profile.DateHint;
import java.util.List;

/**
 * The dates an observed page states, each hint already verified against the stored text, with the source's own version
 * label and the status the kind of notice points to. Kept with the check that observed the page (D-578).
 */
public record ObservedDates(String versionKey, LegalStatus suggestedStatus, List<DateHint> hints) {
}
