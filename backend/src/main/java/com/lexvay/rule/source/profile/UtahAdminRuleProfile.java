package com.lexvay.rule.source.profile;

import java.net.URI;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Text of an R156 administrative rule: on {@code adminrules.utah.gov}, or as a PDF of the rule on {@code dopl.utah.gov}.
 * The text starts at the rule's number and keeps its section headings and its KEY and authorizing lines. The rule's
 * "Date of Last Change" line is its version label, kept as written (D-577).
 */
@Component
public class UtahAdminRuleProfile extends UtahPageProfile {

    private static final Pattern START = Pattern.compile("^R\\d{1,3}-\\d+[a-z]?\\b");
    private static final Pattern DOPL_RULE_PDF = Pattern.compile("^/.*/r\\d{1,3}-[^/]*\\.pdf$");
    /** A label longer than a date line could be is not one, and is not kept. */
    private static final Pattern LAST_CHANGE = Pattern.compile("^Date of Last Change\\s*:?\\s*(\\S.{0,99})$", Pattern.CASE_INSENSITIVE);

    @Override
    public String name() {
        return "utah-admin-rule-1";
    }

    @Override
    public boolean handles(URI url) {
        String host = host(url);
        return host.equals("adminrules.utah.gov") || host.equals("dopl.utah.gov") && DOPL_RULE_PDF.matcher(path(url)).matches();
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
