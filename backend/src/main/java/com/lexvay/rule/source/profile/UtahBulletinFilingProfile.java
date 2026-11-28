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
 * A State Bulletin filing on {@code rules.utah.gov}, or a proposed-rule file under {@code commerce.utah.gov/wp-content/uploads/}. The version
 * label is the filing's DAR file number. The kind of notice, read from a line that is only its name, suggests a status
 * for a person to confirm: a proposed rule and a change in a proposed rule suggest PROPOSED; a notice of effective date
 * suggests FINAL_NOT_EFFECTIVE, or IN_FORCE when the date it states is not after the day of observation; a five-year
 * review or any other notice suggests none (D-577, D-578).
 */
@Component
public class UtahBulletinFilingProfile extends UtahPageProfile {

    private static final Pattern START = Pattern.compile("(?i)^(?:.*\\bDAR File No\\b.*|(?:notice type|type of notice|filing type)\\s*:.*"
            + "|notice of effective date|proposed rule|change in proposed rule|five-year.*)$");
    private static final Pattern NOTICE_LABEL = Pattern.compile("(?i)^(?:notice type|type of notice|filing type)\\s*:\\s*");
    private static final Pattern FILE_NUMBER_IN_ADDRESS = Pattern.compile("/(\\d{1,10})\\.html?$");

    @Override
    public String name() {
        return "utah-bulletin-filing-1";
    }

    @Override
    public boolean handles(URI url) {
        String host = host(url);
        return host.equals("rules.utah.gov") && path(url).startsWith("/publicat/bulletin/")
                || host.equals("commerce.utah.gov") && path(url).startsWith("/wp-content/uploads/");
    }

    @Override
    protected Pattern start() {
        return START;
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
                return filing.group(1);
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
                case "proposed rule", "change in proposed rule" -> {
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
