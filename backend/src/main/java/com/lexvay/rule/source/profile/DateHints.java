package com.lexvay.rule.source.profile;

import com.lexvay.document.QuoteVerifier;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads dates from the words of a page: a label ("Effective", "Effective Date:", "Repealed", "Published", "Adopted")
 * directly followed by a date. Nothing else is a date: not an address, not a file name, not a timestamp of the page.
 * A date that does not exist on the calendar gives no hint. Each hint carries the exact words and their place in the
 * stored text, found by the same quote verifier the evidence uses (product rule 2).
 */
final class DateHints {

    private static final String MONTHS = "(?:January|February|March|April|May|June|July|August|September|October|November|December)";
    private static final String DATE = "(\\d{1,2}/\\d{1,2}/\\d{4}|\\d{4}-\\d{2}-\\d{2}|" + MONTHS + "\\s+\\d{1,2},\\s*\\d{4})";
    private static final String TAIL = "(?:\\s+on)?\\s*:?\\s*" + DATE;

    private record Label(HintKind kind, Pattern pattern) {

        static Label of(HintKind kind, String words) {
            return new Label(kind, Pattern.compile("\\b" + words + TAIL, Pattern.CASE_INSENSITIVE));
        }
    }

    private static final List<Label> LABELS = List.of(
            // "Repealed effective <date>" is a repeal, not a rule taking effect; "may become effective on <date>" on an agency's
            // form of a proposed rule is the day the agency anticipates, which the form itself says is not the effective date.
            Label.of(HintKind.EFFECTIVE, "(?<!repealed\\s)(?<!may become\\s)effective(?:\\s+date)?"),
            Label.of(HintKind.REPEALED, "repealed(?:\\s+effective)?"),
            Label.of(HintKind.PUBLISHED, "(?:published|publication\\s+date)"),
            Label.of(HintKind.ADOPTED, "(?:adopted|date\\s+of\\s+adoption)"));

    /**
     * A page states a handful of dates. Each hint is located with a pass over the whole stored text, so a page of
     * thousands of dated lines, which a fetched page may be, would otherwise cost thousands of passes (SEC-4).
     */
    static final int MAX_HINTS = 50;

    private static final DateTimeFormatter UNITED_STATES = strict("M/d/uuuu");
    private static final DateTimeFormatter LONG = strict("MMMM d, uuuu");

    private DateHints() {
    }

    private static DateTimeFormatter strict(String pattern) {
        return DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH).withResolverStyle(ResolverStyle.STRICT);
    }

    /**
     * The hints stated by {@code lines}, in order of appearance, each once, located in {@code storedText}, the text of
     * the document as stored.
     */
    static List<DateHint> read(List<String> lines, String storedText) {
        List<DateHint> hints = new ArrayList<>();
        Set<String> tried = new HashSet<>();
        for (String line : lines) {
            for (Label label : LABELS) {
                Matcher matcher = label.pattern().matcher(line);
                while (matcher.find()) {
                    Optional<LocalDate> date = parse(matcher.group(1));
                    if (date.isEmpty() || !tried.add(label.kind() + ":" + matcher.group())) {
                        continue;
                    }
                    Optional<QuoteVerifier.Match> found = QuoteVerifier.find(storedText, matcher.group());
                    if (found.isPresent()) {
                        DateHint hint = new DateHint(label.kind(), date.get(), found.get().exactText(),
                                found.get().charStart(), found.get().charEnd());
                        if (!hints.contains(hint)) {
                            hints.add(hint);
                        }
                        if (hints.size() == MAX_HINTS) {
                            return List.copyOf(hints);
                        }
                    }
                }
            }
        }
        return List.copyOf(hints);
    }

    private static Optional<LocalDate> parse(String text) {
        String date = text.strip().replaceAll("\\s+", " ").replaceAll(",(?=\\S)", ", ");
        try {
            if (date.contains("/")) {
                return Optional.of(LocalDate.parse(date, UNITED_STATES));
            }
            return Optional.of(Character.isDigit(date.charAt(0)) ? LocalDate.parse(date) : LocalDate.parse(date, LONG));
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }
}
