package com.lexvay.privacy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * The deterministic screen for student data (product rule 8, PRIV-1): rules over text, never a model, the single place
 * that decides whether a text looks like a student's record. It says which rules fired ({@link ScreenCode}) and never what
 * matched. Every rule leans toward flagging: a held document costs an administrator one click, a leaked record costs far
 * more. The false positives of each rule are listed in docs/decisions/PRIV-1.md (D-784 to D-791).
 *
 * <p>Personal names need no model: a name is a capitalised given name from a list of common given names
 * ({@code privacy/given-names.txt}) followed by a capitalised surname, or "Surname, Given". A name led by a title
 * (Dr., Prof.) or followed by a credential (Ph.D., LPC) is a member of staff and is not counted. A name outside the list
 * is not found, which is the price of needing no model.
 */
@Component
public class PrivacyScreen {

    private static final String MONTH = "(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Sept|Oct|Nov|Dec)[a-z]*\\.?";
    private static final String DATE = "(?i:\\d{1,2}[/.-]\\d{1,2}[/.-](?:\\d{4}|\\d{2})|\\d{4}-\\d{2}-\\d{2}"
            + "|" + MONTH + "\\s+\\d{1,2}(?:st|nd|rd|th)?,?\\s+\\d{4}|\\d{1,2}\\s+" + MONTH + "\\s+\\d{4})";
    private static final String SURNAME = "[A-Z][A-Za-z'’]+(?:-[A-Z][A-Za-z'’]+)?";

    private static final Pattern SSN = Pattern.compile("(?<![\\d-])(?!000|666|9\\d\\d)\\d{3}([- ])(?!00)\\d{2}\\1(?!0000)\\d{4}(?![\\d-])");
    private static final Pattern BIRTH_LABEL = Pattern.compile("(?i:\\b(?:d\\.?o\\.?b\\.?|date of birth|birth ?date|birthday)\\b)[^\\n]{0,30}?" + DATE);
    private static final Pattern BORN = Pattern.compile("(?i:\\bborn\\b)[^\\n]{0,20}?(" + DATE + ")");
    /** A person who might be a student was born in 1960 or later; the biography of a theorist in a syllabus is not a student. */
    private static final Pattern STUDENT_BIRTH_YEAR = Pattern.compile("\\b(?:19[6-9]\\d|20\\d\\d)\\b");
    private static final Pattern EMAIL = Pattern.compile("(?<![A-Za-z0-9._%+-])[A-Za-z0-9._%+-]+@([A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+)");

    private static final Set<String> HEADING_WORDS = Set.of("student", "trainee", "intern", "supervisee", "name", "id", "number", "grade",
            "gpa", "final", "hours", "completed", "logged", "total", "credits", "score", "date", "site", "supervisor");
    private static final Set<String> PERSON_COLUMN = Set.of("student", "trainee", "intern", "supervisee");
    private static final int MAX_HEADING_LENGTH = 80;
    private static final Pattern ROSTER_TITLE = Pattern.compile("(?i)(?:(?:class|course|student|cohort|program) )?roster(?: for .{0,40})?"
            + "|(?:class |course |student )?(?:grade (?:report|sheet|book|roster)|gradebook)(?: .{0,40})?");

    private static final Pattern EVALUATION_OF = Pattern.compile("(?i:evaluation of)[ \\t]+(?<given>[A-Z][a-z]+)(?:[ \\t]+[A-Z]\\.)?[ \\t]+" + SURNAME);
    private static final Pattern SIGNED_BLOCK = Pattern.compile("(?i:signature|signed)[ \\t]*(?:\\([^)\\n]{0,30}\\))?[ \\t]*[:–-]?[ \\t]*"
            + "(?<given>[A-Z][a-z]+)(?:[ \\t]+[A-Z]\\.)?[ \\t]+" + SURNAME + "[^\\n]{0,60}?(?i:dated?)[ \\t]*:?[ \\t]*" + DATE);

    private static final Pattern GIVEN_FIRST = Pattern.compile("(?<![A-Za-z])(?<given>[A-Z][a-z]+)(?:[ \\t]+[A-Z]\\.)?[ \\t]+(?<surname>" + SURNAME + ")(?![A-Za-z])");
    private static final Pattern SURNAME_FIRST = Pattern.compile("(?<![A-Za-z])(?<surname>" + SURNAME + "),[ \\t]+(?<given>[A-Z][a-z]+)(?![A-Za-z])(?![ \\t]+[A-Z][a-z])");
    private static final Pattern TITLE_BEFORE = Pattern.compile("(?i)(?:dr|prof|professor|mr|ms|mrs|mx|rev)\\.?\\s*$");
    private static final Pattern CREDENTIAL_AFTER = Pattern.compile("^,?\\s*(?:Ph\\.?D|Ed\\.?D|Psy\\.?D|LPC|LPCC|LMFT|LCSW|LMHC|LCMHC|NCC|M\\.?D|M\\.?A|M\\.?S|M\\.?Ed)\\b");
    private static final Pattern LIST_CONTEXT = Pattern.compile("(?i)\\b(?:teaching assistants?|graduate assistants?|research assistants?|roster|cohort"
            + "|enrolled|advisees?|supervisees?|trainees?|interns?|practicum students?|class list|student list)\\b");
    private static final int NAMES_NEAR_A_LIST_HEADING = 3;
    private static final int NAMES_ANYWHERE = 8;
    private static final int TITLE_LOOKBEHIND = 12;
    private static final int CREDENTIAL_LOOKAHEAD = 16;

    private final Set<String> givenNames;
    private final Map<String, Pattern> masks = new ConcurrentHashMap<>();

    public PrivacyScreen() {
        try (var lines = new ClassPathResource("privacy/given-names.txt").getContentAsString(java.nio.charset.StandardCharsets.UTF_8).lines()) {
            this.givenNames = lines.map(String::strip).filter(s -> !s.isEmpty()).map(s -> s.toLowerCase(Locale.ROOT)).collect(Collectors.toUnmodifiableSet());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The rules that fired on any of the pages, in the order of {@link ScreenCode}; none means the text passed. */
    public Set<ScreenCode> screen(Collection<String> pages, PrivacySettings settings) {
        Set<ScreenCode> fired = EnumSet.noneOf(ScreenCode.class);
        for (String page : pages) {
            screenPage(page, settings, fired);
        }
        return fired;
    }

    private void screenPage(String text, PrivacySettings settings, Set<ScreenCode> fired) {
        if (SSN.matcher(text).find()) {
            fired.add(ScreenCode.SSN_SHAPE);
        }
        if (birthDate(text)) {
            fired.add(ScreenCode.DATE_OF_BIRTH);
        }
        if (settings.studentIdMasks().stream().anyMatch(mask -> maskPattern(mask).matcher(text).find())) {
            fired.add(ScreenCode.STUDENT_ID_PATTERN);
        }
        if (nonStaffEmail(text, settings.staffEmailDomains())) {
            fired.add(ScreenCode.NON_STAFF_EMAIL);
        }
        if (rosterHeading(text)) {
            fired.add(ScreenCode.ROSTER_HEADING);
        }
        if (signedEvaluation(text)) {
            fired.add(ScreenCode.SIGNED_EVALUATION_BLOCK);
        }
        if (manyNames(text)) {
            fired.add(ScreenCode.MANY_PERSON_NAMES);
        }
    }

    private static boolean birthDate(String text) {
        if (BIRTH_LABEL.matcher(text).find()) {
            return true;
        }
        Matcher born = BORN.matcher(text);
        while (born.find()) {
            if (STUDENT_BIRTH_YEAR.matcher(born.group(1)).find()) {
                return true;
            }
        }
        return false;
    }

    private Pattern maskPattern(String mask) {
        return masks.computeIfAbsent(mask, m -> {
            StringBuilder regex = new StringBuilder("(?<![A-Za-z0-9])");
            for (char c : m.toCharArray()) {
                regex.append(c == '#' ? "\\d" : c == '@' ? "[A-Za-z]" : Pattern.quote(String.valueOf(c)));
            }
            return Pattern.compile(regex.append("(?![A-Za-z0-9])").toString());
        });
    }

    private static boolean nonStaffEmail(String text, List<String> staffDomains) {
        Matcher email = EMAIL.matcher(text);
        while (email.find()) {
            String domain = email.group(1).toLowerCase(Locale.ROOT);
            if (staffDomains.stream().noneMatch(staff -> domain.equals(staff) || domain.endsWith("." + staff))) {
                return true;
            }
        }
        return false;
    }

    /** A line of nothing but heading words with a person column and a grade or hours-completed column, or a roster title. */
    private static boolean rosterHeading(String text) {
        for (String raw : text.split("\\R")) {
            String line = raw.strip();
            if (line.isEmpty() || line.length() > MAX_HEADING_LENGTH) {
                continue;
            }
            if (ROSTER_TITLE.matcher(line).matches()) {
                return true;
            }
            List<String> words = Arrays.stream(line.toLowerCase(Locale.ROOT).split("[^a-z]+")).filter(w -> !w.isEmpty()).toList();
            if (!words.isEmpty() && HEADING_WORDS.containsAll(words) && words.stream().anyMatch(PERSON_COLUMN::contains)
                    && (words.contains("grade") || words.contains("gpa")
                    || (words.contains("hours") && (words.contains("completed") || words.contains("logged") || words.contains("total"))))) {
                return true;
            }
        }
        return false;
    }

    private boolean signedEvaluation(String text) {
        return hasKnownGivenName(EVALUATION_OF.matcher(text)) || hasKnownGivenName(SIGNED_BLOCK.matcher(text));
    }

    private boolean hasKnownGivenName(Matcher matcher) {
        while (matcher.find()) {
            if (givenNames.contains(matcher.group("given").toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private boolean manyNames(String text) {
        Set<String> names = new HashSet<>();
        collectNames(GIVEN_FIRST.matcher(text), text, names);
        collectNames(SURNAME_FIRST.matcher(text), text, names);
        int needed = LIST_CONTEXT.matcher(text).find() ? NAMES_NEAR_A_LIST_HEADING : NAMES_ANYWHERE;
        return names.size() >= needed;
    }

    private void collectNames(Matcher matcher, String text, Set<String> names) {
        while (matcher.find()) {
            String given = matcher.group("given").toLowerCase(Locale.ROOT);
            if (!givenNames.contains(given) || isStaff(text, matcher.start(), matcher.end())) {
                continue;
            }
            names.add(given + " " + matcher.group("surname").toLowerCase(Locale.ROOT));
        }
    }

    private static boolean isStaff(String text, int start, int end) {
        return TITLE_BEFORE.matcher(text.substring(Math.max(0, start - TITLE_LOOKBEHIND), start)).find()
                || CREDENTIAL_AFTER.matcher(text.substring(end, Math.min(text.length(), end + CREDENTIAL_LOOKAHEAD))).find();
    }
}
