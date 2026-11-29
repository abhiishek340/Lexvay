package com.lexvay.rule.source.profile;

import com.lexvay.rule.LegalStatus;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * A State Bulletin filing on {@code rules.utah.gov}, or the agency's form of a filing or an excerpt of the Bulletin: a
 * PDF under {@code /wp-content/uploads/} of {@code commerce.utah.gov} or {@code dopl.utah.gov} whose name carries a rule
 * number ({@code proposed-rule-r156-60e-....pdf}); the same folders hold application forms, which are read as before. The version label is the
 * filing number. The kind of notice, read from a line that is only its name, suggests a status for a person to confirm:
 * a proposed rule, a change in a proposed rule and the agency's "Notice of Substantive Change" form suggest PROPOSED; a
 * notice of effective date suggests FINAL_NOT_EFFECTIVE, or IN_FORCE when the date it states is not after the day of
 * observation; a five-year review or any other notice suggests none (D-577, D-578, D-722).
 *
 * <p>The agency's form (D-722) opens with the form's title and carries the filing number as "Filing ID". It states its
 * dates before the text of the rule it proposes, so only those lines are read for dates: the rule text can mention the
 * effective date of a standard it incorporates. A Bulletin excerpt stops where the next agency's form begins, and its
 * pages repeat a running head, which is furniture.
 */
@Component
public class UtahBulletinFilingProfile extends UtahPageProfile {

    private static final String FORM_TITLE = "notice of (?:non-?)?substantive change";
    private static final Pattern START = Pattern.compile("(?i)^(?:" + FORM_TITLE + "|.*\\bDAR File No\\b.*"
            + "|(?:notice type|type of notice|filing type)\\s*:.*|notice of effective date|proposed rule|change in proposed rule"
            + "|five-year.*)$");
    /** The title of a second form: the first line of whatever follows the filing. */
    private static final Pattern NEXT_FORM = Pattern.compile("(?i)^" + FORM_TITLE + "$");
    /** The heading of the rule text a form proposes: "R156.  Commerce, Professional Licensing." */
    private static final Pattern RULE_TEXT = Pattern.compile("^R\\d{1,3}\\.\\s");
    private static final Pattern NOTICE_LABEL = Pattern.compile("(?i)^(?:notice type|type of notice|type of filing|filing type)\\s*:\\s*");
    private static final Pattern UPLOADED_FILING = Pattern.compile("^/wp-content/uploads/.*\\br\\d{1,3}-\\d+[a-z]?[^/]*\\.pdf$");
    private static final Pattern FILE_NUMBER_IN_ADDRESS = Pattern.compile("/(\\d{1,10})\\.html?$");

    @Override
    public String name() {
        return "utah-bulletin-filing-2";
    }

    @Override
    public boolean handles(URI url) {
        String host = host(url);
        return host.equals("rules.utah.gov") && path(url).startsWith("/publicat/bulletin/")
                || (host.equals("commerce.utah.gov") || host.equals("dopl.utah.gov")) && UPLOADED_FILING.matcher(path(url)).matches();
    }

    @Override
    protected Pattern start() {
        return START;
    }

    /** The first form's title is where the text starts, so the next one is the next filing. */
    @Override
    protected Pattern end() {
        return NEXT_FORM;
    }

    @Override
    protected List<String> hintLines(List<String> lines) {
        return lines.stream().takeWhile(line -> !RULE_TEXT.matcher(line).find()).toList();
    }

    @Override
    protected List<String> identifiers(List<String> lines) {
        return Identifiers.together(Identifiers.filings(lines), Identifiers.adminRules(lines));
    }

    /** The filing number on the page; failing that, the number the bulletin's own address ends in. */
    @Override
    protected String versionKey(URI url, List<String> lines) {
        for (String line : lines) {
            Matcher filing = Identifiers.FILING.matcher(line);
            if (filing.find()) {
                return filing.group(2);
            }
        }
        Matcher inAddress = FILE_NUMBER_IN_ADDRESS.matcher(path(url));
        return inAddress.find() ? inAddress.group(1) : null;
    }

    @Override
    protected LegalStatus suggestedStatus(List<String> lines, List<DateHint> hints, LocalDate observedOn) {
        for (String line : lines) {
            String notice = NOTICE_LABEL.matcher(line).replaceFirst("").strip().replaceAll("[.:]+$", "").toLowerCase(Locale.ROOT);
            switch (notice) {
                case "proposed rule", "change in proposed rule", "cpr (change in proposed rule)", "notice of substantive change" -> {
                    return LegalStatus.PROPOSED;
                }
                case "notice of effective date" -> {
                    return afterNotice(hints, observedOn);
                }
                default -> {
                }
            }
        }
        return null;
    }

    /** In force when the stated date has come; final but not yet in effect when it has not, or when no date is stated. */
    private static LegalStatus afterNotice(List<DateHint> hints, LocalDate observedOn) {
        return hints.stream().filter(hint -> hint.kind() == HintKind.EFFECTIVE).findFirst()
                .filter(hint -> !hint.date().isAfter(observedOn)).isPresent() ? LegalStatus.IN_FORCE : LegalStatus.FINAL_NOT_EFFECTIVE;
    }
}
