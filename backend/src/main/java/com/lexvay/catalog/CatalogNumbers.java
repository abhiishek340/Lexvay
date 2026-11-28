package com.lexvay.catalog;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The one place that turns the words of a catalog into numbers (AC-3, D-607). It reads a number, a range ("3-4", "3 to 4")
 * and a count written as a word ("two"); it never adds, averages or rounds, so nothing here is arithmetic (product rule 3).
 */
final class CatalogNumbers {

    /** One number as a catalog writes it: 60, 3.5, 1,000. At most two decimals, as the stored credits have. */
    static final String NUMBER = "(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,2})?";
    /** A number or a range of two numbers. */
    static final String QUANTITY = NUMBER + "(?:\\s*(?:-|–|—|\\bto\\b)\\s*" + NUMBER + ")?";

    private static final BigDecimal MAX_HOURS = new BigDecimal(100_000);
    /** Credits are stored as {@code numeric(5,2)}: nothing a catalog says about a course can reach a thousand. */
    private static final BigDecimal MAX_CREDITS = new BigDecimal(1000);
    private static final Pattern ONE_QUANTITY = Pattern.compile("^(" + NUMBER + ")(?:\\s*(?:-|–|—|\\bto\\b)\\s*(" + NUMBER + "))?$");
    private static final Map<String, Integer> WORDS = Map.ofEntries(Map.entry("one", 1), Map.entry("two", 2), Map.entry("three", 3),
            Map.entry("four", 4), Map.entry("five", 5), Map.entry("six", 6), Map.entry("seven", 7), Map.entry("eight", 8),
            Map.entry("nine", 9), Map.entry("ten", 10), Map.entry("eleven", 11), Map.entry("twelve", 12));
    /** The counts {@link #count} reads, for a pattern that has to find them. */
    static final String COUNT = "\\d{1,2}|" + String.join("|", WORDS.keySet());

    private CatalogNumbers() {
    }

    /** A positive number written as digits, as hours are; empty for anything else. */
    static Optional<BigDecimal> number(String text) {
        try {
            BigDecimal value = new BigDecimal(text.strip().replace(",", ""));
            return value.signum() > 0 && value.compareTo(MAX_HOURS) < 0 ? Optional.of(value) : Optional.empty();
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    /** {@link #number} for credits, which have to fit the stored column. */
    static Optional<BigDecimal> credits(String text) {
        return number(text).filter(value -> value.compareTo(MAX_CREDITS) < 0);
    }

    /** Credits as a number or as a range whose first number is the smaller; empty for anything else. */
    static Optional<Quantity> creditsRange(String text) {
        Matcher m = ONE_QUANTITY.matcher(text.strip());
        if (!m.matches()) {
            return Optional.empty();
        }
        Optional<BigDecimal> min = credits(m.group(1));
        Optional<BigDecimal> max = m.group(2) == null ? min : credits(m.group(2));
        return min.isPresent() && max.isPresent() && min.get().compareTo(max.get()) <= 0
                ? Optional.of(new Quantity(min.get(), max.get())) : Optional.empty();
    }

    /** A whole count written as digits or as a word, from one to ninety-nine. */
    static Optional<Integer> count(String text) {
        String word = text.strip().toLowerCase(Locale.ROOT);
        if (WORDS.containsKey(word)) {
            return Optional.of(WORDS.get(word));
        }
        return word.matches("\\d{1,2}") && Integer.parseInt(word) > 0 ? Optional.of(Integer.parseInt(word)) : Optional.empty();
    }
}
