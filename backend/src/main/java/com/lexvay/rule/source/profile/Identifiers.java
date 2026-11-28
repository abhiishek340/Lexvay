package com.lexvay.rule.source.profile;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** The numbers by which Utah law is cited: a Code section, an administrative rule, a State Bulletin filing. */
final class Identifiers {

    /** A Code section such as {@code 58-60-405}. The first part is at most two digits and a letter, so an ISO date is not one. */
    private static final Pattern CODE_SECTION = Pattern.compile("(?<![\\w.-])\\d{1,2}[A-Z]?-\\d{1,3}[A-Za-z]?-\\d{1,4}(?:\\.\\d+)?(?![\\w-])");

    /** A rule or a section of it, such as {@code R156-60e} and {@code R156-60e-302}. */
    private static final Pattern ADMIN_RULE = Pattern.compile("(?<![\\w-])R\\d{1,3}-\\d+[a-z]?(?:-\\d+)?(?![\\w-])");

    /** A State Bulletin filing, such as {@code DAR File No. 57656}; the number is the first group. */
    static final Pattern FILING = Pattern.compile("\\bDAR File No\\.?\\s*(\\d{1,10})\\b", Pattern.CASE_INSENSITIVE);

    private Identifiers() {
    }

    static List<String> codeSections(List<String> lines) {
        return find(lines, CODE_SECTION, Matcher::group);
    }

    static List<String> adminRules(List<String> lines) {
        return find(lines, ADMIN_RULE, Matcher::group);
    }

    static List<String> filings(List<String> lines) {
        return find(lines, FILING, match -> "DAR File No. " + match.group(1));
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
