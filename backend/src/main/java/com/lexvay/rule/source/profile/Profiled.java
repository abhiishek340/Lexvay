package com.lexvay.rule.source.profile;

import com.lexvay.rule.LegalStatus;
import java.util.List;

/**
 * What a {@link SourceProfile} made of a fetched page.
 *
 * @param operativeText   the text a change is decided on: the rule or notice without the page's furniture
 * @param identifiers     the section, rule and filing numbers found in it, in order of appearance, each once
 * @param versionKey      the source's own label for this version (a file suffix, a "Date of Last Change", a filing
 *                        number), kept verbatim and never read as a date; null when the source gives none
 * @param hints           the dates the text states, each with the words it was read from
 * @param suggestedStatus the legal status the kind of notice points to, for a person to confirm; null when it points to none
 */
public record Profiled(String operativeText, List<String> identifiers, String versionKey, List<DateHint> hints,
                       LegalStatus suggestedStatus) {
}
