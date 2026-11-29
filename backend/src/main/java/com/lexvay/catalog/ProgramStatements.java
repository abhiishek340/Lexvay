package com.lexvay.catalog;

import com.lexvay.catalog.ProposalPayload.Hours;
import com.lexvay.catalog.ProposalPayload.TotalCredits;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the statements of a page about the whole program: the total credits of the degree and the hours of the practicum
 * and of the internship (AC-3, D-607). Only a statement of one number is read. A range ("60-63 credits", "100 to 150
 * hours") gives no fact, because choosing an end or the middle of it would be arithmetic the product does not do
 * (rule 3), and "3 credit hours of practicum" is credits, not hours. A number that covers the practicum and the internship
 * together ("800 hours Practicum &amp; Internship") is neither one's hours and gives no fact. "Completed 60 hours for the program"
 * and "a total of 60 hours of graduate work" are read as credits, because that is what a catalog's hours are called there.
 */
final class ProgramStatements {

    /** One number, not the end of a longer one, not the end of a range, not the start of one. */
    private static final String ONE = "(?<![\\d.,])(?<![-–—]\\s{0,2})(?<!\\bto\\s{1,2})(" + CatalogNumbers.NUMBER
            + ")(?!\\d)(?![.,]\\d)(?!\\s*(?:-|–|—|\\bto\\b)\\s*\\d)";
    private static final String CREDITS = "(?:semester\\s+|quarter\\s+)?credit(?:\\s+hours?)?s?";
    private static final int FLAGS = Pattern.CASE_INSENSITIVE;

    private static final List<Pattern> TOTAL_CREDITS = List.of(
            Pattern.compile("total\\s+(?:program\\s+)?" + CREDITS + "(?:\\s+(?:required|needed))?(?:\\s+for\\s+(?:the\\s+)?(?:degree|program|graduation))?"
                    + "[\\s:|=]+" + ONE, FLAGS),
            Pattern.compile("(?:program|degree|curriculum)\\s+requires\\s+(?:a\\s+)?(?:total|minimum)(?:\\s+of)?\\s+" + ONE + "\\s+" + CREDITS, FLAGS),
            Pattern.compile(ONE + "\\s+" + CREDITS + "\\s+(?:are\\s+|is\\s+)?required\\s+(?:for|to)\\s+(?:the\\s+)?(?:degree|graduat\\w*|complet\\w*)", FLAGS),
            Pattern.compile("(?:total\\s+of|completed)\\s+" + ONE + "\\s*hours?\\s+(?:of\\s+graduate\\s+work|for\\s+(?:the\\s+)?(?:program|degree))", FLAGS));

    private ProgramStatements() {
    }

    static List<Candidate> read(int pageNumber, String text) {
        List<Candidate> found = new ArrayList<>();
        for (Pattern pattern : TOTAL_CREDITS) {
            Matcher m = pattern.matcher(text);
            while (m.find()) {
                CatalogNumbers.credits(m.group(1)).ifPresent(credits ->
                        found.add(new Candidate(ProposalKind.PROGRAM_TOTAL_CREDITS, new TotalCredits(credits), pageNumber, m.group())));
            }
        }
        hours(pageNumber, text, "practicum", ProposalKind.PRACTICUM_HOURS, found);
        hours(pageNumber, text, "internship", ProposalKind.INTERNSHIP_HOURS, found);
        return found;
    }

    /** "100 clock hour practicum", "600 hours of supervised internship", "Practicum: 100 hours". */
    private static void hours(int pageNumber, String text, String word, ProposalKind kind, List<Candidate> found) {
        String other = word.equals("practicum") ? "internship" : "practicum";
        String and = "\\s{0,3}(?:&|and|/)\\s{0,3}";
        String notCombined = "(?<!\\b" + other + and + ")\\b" + word + "\\b(?!" + and + other + "\\b)";
        List<Pattern> shapes = List.of(
                Pattern.compile(ONE + "[\\s-]*(?:(?:clock|contact|supervised|direct|clinical|field)[\\s-]+)*hours?\\s+(?:of\\s+)?"
                        + "(?:(?:supervised|clinical|field|counseling)\\s+)*" + notCombined, FLAGS),
                Pattern.compile(notCombined + "(?:\\s+hours)?\\s*(?::|\\bof\\b|\\brequires?\\b|\\bis\\b|\\bconsists\\s+of\\b)\\s*(?:a\\s+)?"
                        + "(?:minimum\\s+of\\s+|at\\s+least\\s+)?" + ONE + "\\s*(?:clock\\s+|contact\\s+)?hours?\\b", FLAGS));
        for (Pattern shape : shapes) {
            Matcher m = shape.matcher(text);
            while (m.find()) {
                CatalogNumbers.number(m.group(1)).ifPresent((BigDecimal hours) ->
                        found.add(new Candidate(kind, new Hours(hours), pageNumber, m.group())));
            }
        }
    }
}
