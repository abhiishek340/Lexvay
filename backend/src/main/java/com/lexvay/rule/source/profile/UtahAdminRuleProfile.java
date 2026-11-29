package com.lexvay.rule.source.profile;

import java.net.URI;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Text of an administrative rule on {@code adminrules.utah.gov}. The text starts at the rule's number and keeps its
 * section headings and its KEY and authorizing lines. The rule's "Date of Last Change" line is its version label, kept
 * as written (D-577). The site renders its rules with JavaScript, so a fetch of it has no rule text (D-723): this
 * profile reads the layout of the rule text itself, which the agency forms of the State Bulletin also carry, and has not
 * been run on a page of that site.
 */
@Component
public class UtahAdminRuleProfile extends UtahPageProfile {

    private static final Pattern START = Pattern.compile("^R\\d{1,3}-\\d+[a-z]?\\b");
    /** A label longer than a date line could be is not one, and is not kept. */
    private static final Pattern LAST_CHANGE = Pattern.compile("^Date of Last Change\\s*:?\\s*(\\S.{0,99})$", Pattern.CASE_INSENSITIVE);

    @Override
    public String name() {
        return "utah-admin-rule-2";
    }

    @Override
    public boolean handles(URI url) {
        return host(url).equals("adminrules.utah.gov");
    }

    @Override
    protected Pattern start() {
        return START;
    }

    /** The rule's own numbers and the Code sections its authorizing line cites. */
    @Override
    protected List<String> identifiers(List<String> lines) {
        return Identifiers.together(Identifiers.adminRules(lines), Identifiers.codeSections(lines));
    }

    @Override
    protected String versionKey(URI url, List<String> lines) {
        return lines.stream().map(LAST_CHANGE::matcher).filter(Matcher::matches).map(label -> label.group(1).strip()).findFirst().orElse(null);
    }
}
