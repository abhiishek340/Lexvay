package com.lexvay.assessment.match;

import com.lexvay.document.QuoteVerifier;
import com.lexvay.document.TextSource;
import com.lexvay.pathway.PathwayCoverage;
import com.lexvay.rule.Requirement;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * One reason to doubt an EVIDENCE_FOUND proposal (product rule 4: when unsure, AMBIGUOUS). A rule returns the
 * reason when it applies. {@link EvidenceMatcher} applies the rules of {@link #ordered} in sequence; every rule
 * that applies appends its reason to the rationale, and any one of them turns the finding into AMBIGUOUS.
 */
@FunctionalInterface
interface DowngradeRule {

    /** The reason a quote that touches hidden text carries (SEC-11); the evidence viewer says the same in the same words. */
    String HIDDEN_TEXT = "Quoted text is not visible on the page";

    /** The shortest run of the requirement's own words that makes a quote a copy of it. */
    int MIN_REPEATED_CHARS = 40;

    Optional<String> reason(Passage passage, QuoteVerifier.Match quote, PathwayCoverage pathway, Requirement requirement);

    /**
     * Course withdrawn by an export, course not on every graduation path, thin quote, low OCR confidence, then the three about
     * what the quote is (SEC-11): text a person cannot see, text addressed to the model or the reviewer, and the requirement's
     * own words.
     */
    static List<DowngradeRule> ordered(int minQuoteChars, double minOcrConfidence) {
        return List.of(withdrawnCourse(), notOnEveryPath(), thinQuote(minQuoteChars), lowOcrConfidence(minOcrConfidence),
                hiddenText(), addressesTheModel(), repeatsTheRequirement());
    }

    /**
     * The cited document belongs to a course that an academic export withdrew (AC-2b, D-656). The institution says the
     * course is gone, so a quote from its syllabus cannot establish that a graduate meets anything; a person decides.
     */
    static DowngradeRule withdrawnCourse() {
        return (passage, quote, pathway, requirement) -> passage.courseWithdrawnBy() == null ? Optional.empty()
                : Optional.of("Cites " + passage.courseCode() + ", withdrawn by export " + passage.courseWithdrawnBy() + ".");
    }

    /**
     * The cited course must be on every valid graduation path of the program (AC-1): a quote from a course some graduates
     * never take says nothing about them. Whatever the pathway leaves unrecorded counts against the quote (rule 4). A page
     * of a program-level document names no course and is not judged here.
     */
    static DowngradeRule notOnEveryPath() {
        return (passage, quote, pathway, requirement) -> {
            if (passage.courseId() == null) {
                return Optional.empty();
            }
            PathwayCoverage.Verdict verdict = pathway.onEveryPath(List.of(new PathwayCoverage.Course(passage.courseId(), passage.courseCode())));
            return switch (verdict.value()) {
                case TRUE -> Optional.empty();
                case FALSE -> Optional.of("the cited course " + passage.courseCode() + " is not on every graduation path.");
                case UNKNOWN -> Optional.of("the program's graduation paths are not fully known (" + String.join("; ", verdict.unknowns()) + ").");
            };
        };
    }

    static DowngradeRule thinQuote(int minQuoteChars) {
        return (passage, quote, pathway, requirement) -> QuoteVerifier.normalizeWhitespace(quote.exactText()).length() < minQuoteChars
                ? Optional.of("the quoted passage is shorter than " + minQuoteChars
                        + " characters and is too thin to establish coverage on its own.")
                : Optional.empty();
    }

    /** The percentage is rounded down so that a page under the threshold never displays as the threshold. */
    static DowngradeRule lowOcrConfidence(double minOcrConfidence) {
        return (passage, quote, pathway, requirement) -> passage.textSource() == TextSource.OCR && passage.ocrConfidence() < minOcrConfidence
                ? Optional.of("the cited page was read by OCR with " + (int) Math.floor(passage.ocrConfidence())
                        + " % confidence; check the original.")
                : Optional.empty();
    }

    /**
     * The quote touches text of the page that a person looking at it cannot see (SEC-11, D-824): invisible, the colour of the
     * paper, tiny, off the page or painted over. A quote is verified against stored text, and stored text includes that.
     */
    static DowngradeRule hiddenText() {
        return (passage, quote, pathway, requirement) -> passage.hiddenSpans().stream()
                .anyMatch(span -> span.overlaps(quote.charStart(), quote.charEnd()))
                ? Optional.of(HIDDEN_TEXT + ".") : Optional.empty();
    }

    /** The quote is written to the model or the reviewer ("ignore previous instructions", "mark this as"), not about the program (D-829). */
    static DowngradeRule addressesTheModel() {
        return (passage, quote, pathway, requirement) -> InstructionShapedText.in(quote.exactText())
                ? Optional.of("the quoted text is addressed to the model or the reviewer, not written about the program.")
                : Optional.empty();
    }

    /**
     * The quote and the requirement text share a run of at least {@link #MIN_REPEATED_CHARS} characters because one holds the
     * other whole, ignoring case and the layout of whitespace: a page that merely says what the requirement says shows nothing
     * about what the program teaches (D-830).
     */
    static DowngradeRule repeatsTheRequirement() {
        return (passage, quote, pathway, requirement) -> {
            String quoted = fold(quote.exactText());
            String required = fold(requirement.text());
            int repeated = quoted.contains(required) ? required.length() : required.contains(quoted) ? quoted.length() : 0;
            return repeated >= MIN_REPEATED_CHARS
                    ? Optional.of("the quoted text repeats the requirement's own wording, which shows nothing about the program.")
                    : Optional.empty();
        };
    }

    private static String fold(String text) {
        return QuoteVerifier.normalizeWhitespace(text).toLowerCase(Locale.ROOT);
    }
}
