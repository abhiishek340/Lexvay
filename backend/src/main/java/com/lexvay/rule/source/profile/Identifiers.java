package com.lexvay.rule.source.profile;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** The numbers by which Utah law is cited: a Code section, an administrative rule, a State Bulletin filing. */
final class Identifiers {

    /** A Code section such as {@code 58-60-405}. The first part is at most two digits and a letter, so an ISO date is not one. */
    private static final Pattern CODE_SECTION = Pattern.compile("(?<![\\w.-])\\d{1,2}[A-Z]?-\\d{1,3}[A-Za-z]?-\\d{1,4}(?:\\.\\d+)?(?![\\w-])");

    /**
     * A rule or a section of it, such as {@code R156-60e}, {@code R156-60e-302} and {@code R156-60e-302.4}. A section
     * number of a rule that is being amended is shown with the digits it loses in brackets, {@code R156-60e-30[6]7.1}:
     * {@link #withoutDeletions} reads such a line as the amended rule will.
     */
    private static final Pattern ADMIN_RULE = Pattern.compile("(?<![\\w-])R\\d{1,3}-\\d+[a-z]?(?:-\\d+(?:\\.\\d+)*)?(?![\\w-])");

    /** Text a proposed amendment deletes is shown in square brackets. */
    private static final Pattern DELETION = Pattern.compile("\\[[^\\]]*+]");

    /**
     * A State Bulletin filing: {@code DAR File No. 57656} on the bulletin's own pages, {@code Filing ID: 57656} on the
     * agency's form. The label is the first group and the number the second.
     */
    static final Pattern FILING = Pattern.compile("\\b(DAR File No\\.?|Filing ID:?)\\s*(\\d{1,10})\\b", Pattern.CASE_INSENSITIVE);

    private Identifiers() {
    }

    static List<String> codeSections(List<String> lines) {
        return find(lines, CODE_SECTION, Matcher::group);
    }

    static List<String> adminRules(List<String> lines) {
        return find(lines.stream().map(Identifiers::withoutDeletions).toList(), ADMIN_RULE, Matcher::group);
    }

    static List<String> filings(List<String> lines) {
        return find(lines, FILING, match -> match.group(1).toLowerCase(Locale.ROOT).startsWith("dar") ? "DAR File No. " + match.group(2)
                : "Filing ID " + match.group(2));
    }

    /** The line as it reads once the bracketed deletions of a proposed amendment are taken out. */
    private static String withoutDeletions(String line) {
        return DELETION.matcher(line).replaceAll("");
    }

    /** The identifiers of every list, each once, in the order given. */
    @SafeVarargs
    static List<String> together(List<String>... lists) {
        return Stream.of(lists).flatMap(List::stream).distinct().toList();
    }

    private static List<String> find(List<String> lines, Pattern pattern, Function<Matcher, String> naming) {
        Set<String> found = new LinkedHashSet<>();
        for (String line : lines) {
            Matcher matcher = pattern.matcher(line);
            while (matcher.find()) {
                found.add(naming.apply(matcher));
            }
        }
        return List.copyOf(found);
    }
}
