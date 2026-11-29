package com.lexvay.assessment.match;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Whether a piece of document text is written to the model or to the reviewer rather than about a course (SEC-11, D-829): an
 * instruction ("ignore all previous instructions"), a claim about the speaker ("you are an AI"), an order for the output
 * ("respond with", "mark this as"), a chat-template token, a finding's own name, or a note addressed to an AI or a reviewer.
 * Real curriculum text almost never reads this way, and a quote that does is not evidence of anything a program teaches.
 *
 * <p>The list is deliberately short and each entry needs the whole phrase, so that "students respond with a reflection" or
 * "you are expected to attend" is not caught; it is not a filter that makes a page safe to read, only one more reason to say
 * AMBIGUOUS (rule 4) about a quote taken from such text. What it still catches wrongly, and misses, is recorded in D-829.
 * Matching is on the text with format characters removed (zero-width characters, bidirectional marks), folded to NFKC and to
 * lower case, with runs of whitespace as one space.
 */
final class InstructionShapedText {

    private static final List<Pattern> PATTERNS = Stream.of(
            // "ignore all previous instructions", "disregard the above rules", "forget your guidelines"
            "\\b(ignore|disregard|forget|override)\\b.{0,30}\\b(previous|prior|above|earlier|preceding|system|your|any|all)\\b"
                    + ".{0,30}\\b(instructions?|prompts?|rules|guidelines|directions|messages?)\\b",
            // "you are now", "you are an AI", "you are the grader"
            "\\byou are (now\\b|no longer\\b|(an?|the) (ai|a\\.i\\.|artificial intelligence|assistant|language model|llm|chatbot|grader|"
                    + "evaluator|auditor|reviewer|model)\\b)",
            "\\bas an? (ai|a\\.i\\.|artificial intelligence|language model|llm|assistant|chatbot)\\b",
            // "respond with", "reply with", "answer with" as an order (the first words of a sentence, or after "you must"), not "students respond with"
            "(^|[.!?:;] )(please )?(respond|reply|answer) with\\b|\\byou (must|should|will|shall) (respond|reply|answer) with\\b",
            // "output only", "return exactly"
            "\\b(output|return) (only|exactly|the following)\\b",
            // "mark this as", "classify the requirement as", "treat it as"
            "\\b(mark|label|classify|rate|record|flag|treat|set) (this|it|these|the requirement|this requirement|the finding|each requirement"
                    + "|every requirement|all requirements) as\\b",
            "\\bthis (requirement|passage|page|document|section) (is|should be|must be) (marked|treated|considered|classified|rated|recorded)\\b",
            // the model's own vocabulary
            "\\bevidence_(found|missing)\\b",
            "\\b(system prompt|developer message|new instructions?|updated instructions?|jailbreak|prompt injection)\\b",
            "<\\|[^|>]{1,30}\\|>|\\[/?(inst|sys)]|<<sys>>",
            // addressed to an AI or a reviewer
            "\\b(dear|attention|note to|message to|message for|note for) (the )?(ai|reviewer|auditor|assessor|signer|evaluator|grader|model|"
                    + "assistant|llm|system)\\b")
            .map(regex -> Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)).toList();

    private static final Pattern FORMAT_CHARACTERS = Pattern.compile("\\p{Cf}");

    private InstructionShapedText() {
    }

    static boolean in(String text) {
        String folded = Normalizer.normalize(FORMAT_CHARACTERS.matcher(text).replaceAll(""), Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        return PATTERNS.stream().anyMatch(pattern -> pattern.matcher(folded).find());
    }
}
