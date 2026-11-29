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
 * directly followed by a date. "MAY become effective on" followed by a date is the day an agency expects a proposed rule
 * to take effect, a different thing: its quote is the whole sentence and the note after it that says the day is not the
 * effective date, when the page has one (D-800). Nothing else is a date: not an address, not a file name, not a timestamp of the page.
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

    /** "This rule change MAY become effective on: 01/07/2100", from the start of the sentence when the line has it. */
    private static final Pattern ANTICIPATED = Pattern.compile("(?:\\bThis\\s+rule\\s+change\\s+)?\\bMAY\\s+become\\s+effective" + TAIL,
            Pattern.CASE_INSENSITIVE);
    /** The line under it: "NOTE: The date above is ... It is NOT the effective date." */
    private static final Pattern NOT_THE_EFFECTIVE_DATE = Pattern.compile("^NOTE\\b.*\\bNOT\\s+the\\s+effective\\s+date\\b.*$",
            Pattern.CASE_INSENSITIVE);
    /** The database keeps a quote of at most 300 characters (V030). */
    private static final int MAX_QUOTE_CHARS = 300;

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
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            Matcher anticipated = ANTICIPATED.matcher(line);
            while (anticipated.find()) {
                String note = i + 1 < lines.size() && NOT_THE_EFFECTIVE_DATE.matcher(lines.get(i + 1)).matches() ? lines.get(i + 1) : null;
                if (add(hints, tried, HintKind.ANTICIPATED_EFFECTIVE, anticipated.group(1), anticipated.group(), note, storedText)) {
                    return List.copyOf(hints);
                }
            }
            for (Label label : LABELS) {
                Matcher matcher = label.pattern().matcher(line);
                while (matcher.find()) {
                    if (add(hints, tried, label.kind(), matcher.group(1), matcher.group(), null, storedText)) {
                        return List.copyOf(hints);
                    }
                }
            }
        }
        return List.copyOf(hints);
    }

    /**
     * Adds the hint when its date exists and its words, with the note after them when it fits, are in the stored text, and
     * those words were not tried before. Returns whether the page has stated as many dates as are kept.
     */
    private static boolean add(List<DateHint> hints, Set<String> tried, HintKind kind, String dateText, String words, String note,
                               String storedText) {
        Optional<LocalDate> date = parse(dateText);
        if (date.isEmpty() || !tried.add(kind + ":" + words)) {
            return false;
        }
        Optional<QuoteVerifier.Match> found = QuoteVerifier.find(storedText, words);
        if (found.isEmpty()) {
            return false;
        }
        Optional<QuoteVerifier.Match> withNote = note == null ? Optional.empty() : QuoteVerifier.find(storedText, words + " " + note);
        QuoteVerifier.Match quote = withNote.filter(match -> match.exactText().length() <= MAX_QUOTE_CHARS).orElse(found.get());
        DateHint hint = new DateHint(kind, date.get(), quote.exactText(), quote.charStart(), quote.charEnd());
        if (!hints.contains(hint)) {
            hints.add(hint);
        }
        return hints.size() == MAX_HINTS;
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
