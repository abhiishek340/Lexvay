package com.lexvay.catalog;

import com.lexvay.catalog.ProposalPayload.ChoiceGroup;
import com.lexvay.catalog.ProposalPayload.CourseDescription;
import com.lexvay.catalog.ProposalPayload.Member;
import com.lexvay.catalog.ProposalPayload.RequiredCourse;
import com.lexvay.document.QuoteVerifier;
import com.lexvay.pathway.GroupKind;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the courses of one page of a catalog: the rows of a requirements table, the "choose n of" blocks that follow a
 * heading, and the description under a course's heading (AC-3, D-607).
 *
 * <p>A page is read as a stream of cells, which is how both layouts reach it: a text layer puts a table row on a line whose
 * cells are separated by a tab or a bar, and a web page puts every cell on a line of its own. A row is a course code, a
 * title and a credits cell, in that order. Credits are never taken from a number that merely ends a title: they are their
 * own cell or carry a unit ("3 credits", "(3)"). A row without them gives no fact. A course row is a required course
 * only under a heading that says required or core, and a member of a group only under a "choose" heading; anywhere else
 * it is read for nothing, because when the page does not say, the reader does not guess (product rule 4).
 */
final class CatalogReader {

    /** A cell of the page: its text, stripped, and where it sits in the stored text of the page. */
    record Cell(String text, int start, int end) {
    }

    /** A subject of two to five capitals, or two words as a department writes it ("ED PS 6051", "ED PS6010"), then the number. */
    private static final Pattern CODE = Pattern.compile("^([A-Z]{2,5}|[A-Z]{2}\\s[A-Z]{2,3})\\s?(\\d{3,4}[A-Z]?)(?![A-Za-z0-9])");
    /** Words that look like a course prefix at the start of a heading: "FALL 2026". */
    private static final Set<String> NOT_A_SUBJECT = Set.of("FALL", "WINTER");
    private static final String UNIT = "(?:semester\\s+|quarter\\s+)?(?:credits?|credit\\s+hours?|cr\\.?|units?)";
    private static final Pattern CREDITS_CELL = Pattern.compile("^(" + CatalogNumbers.QUANTITY + ")(?:\\s*" + UNIT + ")?\\.?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern TRAILING_UNIT = Pattern.compile("^(.*?\\S)[\\s,;–—-]*\\(?\\s*(" + CatalogNumbers.QUANTITY + ")\\s*" + UNIT + "\\s*\\)?\\.?$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern TRAILING_PARENTHESES = Pattern.compile("^(.*?\\S)\\s*\\(\\s*(" + CatalogNumbers.QUANTITY + ")\\s*\\)\\.?$");
    private static final Pattern REQUIRED_HEADING = Pattern.compile("^(?:required|core)\\b.{0,80}$", Pattern.CASE_INSENSITIVE);
    private static final String CHOOSE = "^(?:choose|select|take|complete)\\s+";
    private static final String FROM_LIST = "(?:of|from)\\s+(?:the\\s+)?(?:following|these|below|listed)\\b.{0,60}$";
    private static final Pattern CHOOSE_COUNT = Pattern.compile(CHOOSE + "(?:any\\s+|exactly\\s+|at\\s+least\\s+)?(" + CatalogNumbers.COUNT
            + ")\\s+(?:(?:elective\\s+)?courses?\\s+)?" + FROM_LIST, Pattern.CASE_INSENSITIVE);
    private static final Pattern CHOOSE_CREDITS = Pattern.compile(CHOOSE + "(?:at\\s+least\\s+|a\\s+minimum\\s+of\\s+|minimum\\s+of\\s+)?("
            + CatalogNumbers.NUMBER + ")\\s+(?:semester\\s+|quarter\\s+)?(?:credits?|credit\\s+hours?)\\s+" + FROM_LIST, Pattern.CASE_INSENSITIVE);
    /** "Assessment and Measurement (6 Hours Required)", "Counseling Theory and Practice (23 Hours)": the hours the listed courses have to give. */
    private static final Pattern CREDIT_HOURS_GROUP = Pattern.compile("^[^;:()]{1,80}?\\s*\\(\\s*(" + CatalogNumbers.NUMBER
            + ")\\s+(?:credit\\s+)?hours?(?:\\s+required)?\\s*\\)\\s*:?$", Pattern.CASE_INSENSITIVE);
    private static final int MAX_LABEL = 100;
    private static final Pattern TABLE_HEADER = Pattern.compile("^(?:code|course|course code|course number|title|course title|credits?|credit hours?"
            + "|hours|units?|prerequisites?|notes?)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern CONNECTOR = Pattern.compile("^(?:or|and)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern METADATA = Pattern.compile("^(?:prerequisites?|co-?requisites?|offered|credits?|cross-listed|grading|repeatable|typically offered)\\b.*",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DESCRIPTION_LABEL = Pattern.compile("^description\\s*[:.–—-]?\\s*", Pattern.CASE_INSENSITIVE);
    private static final Pattern DESCRIPTION_LABEL_ONLY = Pattern.compile("^description\\s*[:.–—-]?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern SENTENCE_END = Pattern.compile("[.!?][\"')\\]]*$");
    private static final int MAX_MEMBERS = 100;
    private static final int MAX_TITLE = 200;
    /**
     * A row's cell is a title of at most {@link #MAX_TITLE} characters and, at the most, a unit and credits after it. A longer
     * cell is not a row, and is not given to the patterns that read one: a stripped cell of blanks or separators is the
     * input on which they take time quadratic in its length (SEC-4).
     */
    private static final int MAX_ROW_CELL = MAX_TITLE + 100;
    private static final int MAX_HEADER_TITLE = 100;
    private static final int MAX_DESCRIPTION_CELLS = 12;
    private static final int MAX_LINES_BEFORE_LABEL = 6;
    private static final int MAX_DESCRIPTION = 2000;
    private static final int MIN_DESCRIPTION_WORDS = 5;
    private static final int MAX_SKIPPED_BEFORE_DESCRIPTION = 3;

    private enum Section { NONE, REQUIRED, CHOICE }

    /** What a row of the page says; {@code credits} is null when the row has no credits cell, and {@code next} is the first cell after it. */
    private record Row(String code, String title, Quantity credits, int next) {
    }

    /** A "choose" block while its rows are being read. */
    private static final class OpenGroup {
        final String label;
        final GroupKind rule;
        final Integer minCount;
        final BigDecimal minCredits;
        final int start;
        int end;
        final Map<String, Member> members = new LinkedHashMap<>();

        OpenGroup(String label, GroupKind rule, Integer minCount, BigDecimal minCredits, Cell heading) {
            this.label = label;
            this.rule = rule;
            this.minCount = minCount;
            this.minCredits = minCredits;
            this.start = heading.start();
            this.end = heading.end();
        }
    }

    private final int pageNumber;
    private final String text;
    private final List<Cell> cells;
    private final List<Candidate> found = new ArrayList<>();
    private Section section = Section.NONE;
    private OpenGroup group;

    private CatalogReader(int pageNumber, String text) {
        this.pageNumber = pageNumber;
        this.text = text;
        this.cells = cells(text);
    }

    static List<Candidate> read(int pageNumber, String text) {
        CatalogReader reader = new CatalogReader(pageNumber, text);
        reader.run();
        return reader.found;
    }

    /** The cells of a page: its lines, cut at tabs and bars, stripped, without the empty ones. */
    static List<Cell> cells(String text) {
        List<Cell> cells = new ArrayList<>();
        int pieceStart = 0;
        for (int i = 0; i <= text.length(); i++) {
            if (i == text.length() || text.charAt(i) == '\n' || text.charAt(i) == '\t' || text.charAt(i) == '|') {
                addStripped(text, pieceStart, i, cells);
                pieceStart = i + 1;
            }
        }
        return cells;
    }

    private static void addStripped(String text, int from, int to, List<Cell> cells) {
        int start = from;
        int end = to;
        while (start < end && Character.isWhitespace(text.charAt(start))) {
            start++;
        }
        while (end > start && Character.isWhitespace(text.charAt(end - 1))) {
            end--;
        }
        if (end > start) {
            cells.add(new Cell(text.substring(start, end), start, end));
        }
    }

    private void run() {
        int i = 0;
        while (i < cells.size()) {
            Cell cell = cells.get(i);
            Matcher code = CODE.matcher(cell.text());
            if (code.find() && !NOT_A_SUBJECT.contains(code.group(1))) {
                Optional<Row> row = row(i, code);
                if (row.isPresent()) {
                    take(row.get(), cells.get(i), cells.get(row.get().next() - 1));
                    if (section == Section.NONE) {
                        description(row.get(), cells.get(row.get().next() - 1)).ifPresent(found::add);
                    }
                    i = row.get().next();
                    continue;
                }
            }
            i = other(i);
        }
        closeGroup(true);
    }

    /** A cell that is not a course row: a heading, a table header, an "or", or the end of whatever came before. */
    private int other(int i) {
        String cell = cells.get(i).text();
        if (TABLE_HEADER.matcher(cell).matches() || (CONNECTOR.matcher(cell).matches() && section == Section.CHOICE)) {
            return i + 1;
        }
        if (group != null && !isSectionHeading(cell) && startsCourseRow(i + 1)) {
            group = null;
        }
        closeGroup(false);
        section = Section.NONE;
        if (cell.length() > MAX_LABEL) {
            return i + 1;
        }
        Matcher count = CHOOSE_COUNT.matcher(cell);
        Matcher credits = CHOOSE_CREDITS.matcher(cell);
        Matcher hoursGroup = CREDIT_HOURS_GROUP.matcher(cell);
        if (count.matches() && CatalogNumbers.count(count.group(1)).isPresent()) {
            group = new OpenGroup(label(cell), GroupKind.CHOOSE_COUNT, CatalogNumbers.count(count.group(1)).get(), null, cells.get(i));
            section = Section.CHOICE;
        } else if (credits.matches() && CatalogNumbers.credits(credits.group(1)).isPresent()) {
            group = new OpenGroup(label(cell), GroupKind.CHOOSE_CREDITS, null, CatalogNumbers.credits(credits.group(1)).get(), cells.get(i));
            section = Section.CHOICE;
        } else if (REQUIRED_HEADING.matcher(cell).matches()) {
            section = Section.REQUIRED;
        } else if (hoursGroup.matches() && CatalogNumbers.credits(hoursGroup.group(1)).isPresent()) {
            group = new OpenGroup(label(cell), GroupKind.CHOOSE_CREDITS, null, CatalogNumbers.credits(hoursGroup.group(1)).get(), cells.get(i));
            section = Section.CHOICE;
        }
        return i + 1;
    }

    /** A line that opens a required section or a block of choices: what is allowed to end a block of courses. */
    private static boolean isSectionHeading(String cell) {
        return REQUIRED_HEADING.matcher(cell).matches() || CHOOSE_COUNT.matcher(cell).matches() || CHOOSE_CREDITS.matcher(cell).matches()
                || CREDIT_HOURS_GROUP.matcher(cell).matches();
    }

    private boolean startsCourseRow(int i) {
        if (i >= cells.size()) {
            return false;
        }
        Matcher code = CODE.matcher(cells.get(i).text());
        return code.find() && !NOT_A_SUBJECT.contains(code.group(1)) && row(i, code).isPresent();
    }

    private static String label(String heading) {
        return heading.replaceAll("[\\s:]+$", "");
    }

    /** What a course row means where it stands. */
    private void take(Row row, Cell first, Cell last) {
        switch (section) {
            case REQUIRED -> {
                if (row.credits() != null) {
                    found.add(new Candidate(ProposalKind.REQUIRED_COURSE, new RequiredCourse(row.code(), row.title(), row.credits()),
                            pageNumber, text.substring(first.start(), last.end())));
                }
            }
            case CHOICE -> {
                group.members.putIfAbsent(row.code(), new Member(row.code(), row.title(), row.credits()));
                group.end = last.end();
            }
            case NONE -> {
            }
        }
    }

    /**
     * Ends the open "choose" block and proposes it when the page read it completely. A block of credits that runs to the end of
     * the page may go on over the next one, whose rows nobody reads together with it, so it is not proposed; and a block that
     * a line which is not a heading interrupted and whose rows then go on (a title that wraps) was read only in part, so
     * {@link #other} drops it before it gets here.
     */
    private void closeGroup(boolean endOfPage) {
        if (group != null && !group.members.isEmpty() && group.members.size() <= MAX_MEMBERS
                && (group.minCount == null || group.minCount <= group.members.size())
                && !(endOfPage && group.rule == GroupKind.CHOOSE_CREDITS)) {
            found.add(new Candidate(ProposalKind.CHOICE_GROUP, new ChoiceGroup(group.label, group.rule, group.minCount, group.minCredits,
                    List.copyOf(group.members.values())), pageNumber, text.substring(group.start, group.end)));
        }
        group = null;
    }

    /**
     * The row that starts at cell {@code i}: the code and a title, in the code's cell or in the next, then the credits in
     * the title's cell, with a unit, or in the cell after it. A row with no usable title is not a row.
     */
    private Optional<Row> row(int i, Matcher code) {
        String courseCode = code.group(1).replace(" ", "") + " " + code.group(2);
        String rest = cells.get(i).text().substring(code.end()).replaceFirst("^[\\s.:–—-]+", "");
        int titleCell = i;
        if (rest.isEmpty()) {
            if (i + 1 >= cells.size() || CODE.matcher(cells.get(i + 1).text()).find() || CREDITS_CELL.matcher(cells.get(i + 1).text()).matches()) {
                return Optional.empty();
            }
            titleCell = i + 1;
            rest = cells.get(titleCell).text();
        }
        if (rest.length() > MAX_ROW_CELL) {
            return Optional.empty();
        }
        Optional<Row> inline = withUnit(rest, courseCode, titleCell + 1);
        if (inline.isPresent()) {
            return inline;
        }
        String title = title(rest);
        if (title.isEmpty() || title.length() > MAX_TITLE || !(Character.isUpperCase(title.charAt(0)) || Character.isDigit(title.charAt(0)))) {
            return Optional.empty();
        }
        int creditsCell = titleCell + 1;
        if (creditsCell < cells.size()) {
            Matcher credits = CREDITS_CELL.matcher(cells.get(creditsCell).text());
            if (credits.matches()) {
                Optional<Quantity> quantity = CatalogNumbers.creditsRange(credits.group(1));
                return Optional.of(new Row(courseCode, title, quantity.orElse(null), creditsCell + 1));
            }
        }
        return Optional.of(new Row(courseCode, title, null, titleCell + 1));
    }

    /** A title with its credits in the same cell, with a unit or in parentheses; empty when the cell has no such ending. */
    private static Optional<Row> withUnit(String rest, String courseCode, int next) {
        for (Pattern pattern : List.of(TRAILING_UNIT, TRAILING_PARENTHESES)) {
            Matcher m = pattern.matcher(rest);
            if (m.matches()) {
                String title = title(m.group(1));
                Optional<Quantity> credits = CatalogNumbers.creditsRange(m.group(2));
                if (credits.isPresent() && !title.isEmpty() && title.length() <= MAX_TITLE) {
                    return Optional.of(new Row(courseCode, title, credits.get(), next));
                }
            }
        }
        return Optional.empty();
    }

    private static String title(String text) {
        return text.replaceAll("[\\s,;:]+$", "").strip();
    }

    /**
     * The description under a course heading, in the cells that follow its row: after the credits and the lines of
     * metadata, or after a line that only says "Description", the first paragraph, a label such as "Description:" removed.
     * It is read only from a heading: a row that shares its line with other cells is a table row, and a heading needs
     * credits or a "Description" label as proof that a course page, not a list of titles, follows. It must be a plain
     * heading (a short title that starts with a capital) and the paragraph a whole sentence of some length.
     */
    private Optional<Candidate> description(Row row, Cell last) {
        if (row.title().length() > MAX_HEADER_TITLE || !endsItsLine(row, last)) {
            return Optional.empty();
        }
        int i = labelLine(row.next()).orElse(row.next());
        boolean labelled = i > row.next();
        for (int skipped = 0; !labelled && i < cells.size() && skipped < MAX_SKIPPED_BEFORE_DESCRIPTION && isLead(cells.get(i).text()); skipped++) {
            i++;
        }
        if (i >= cells.size() || isCourseOrHeading(cells.get(i).text())) {
            return Optional.empty();
        }
        Cell first = cells.get(i);
        Matcher label = DESCRIPTION_LABEL.matcher(first.text());
        boolean labelHere = label.find();
        if (row.credits() == null && !labelled && !labelHere) {
            return Optional.empty();
        }
        int start = first.start() + (labelHere ? label.end() : 0);
        int end = first.end();
        int used = 1;
        while (!SENTENCE_END.matcher(text.substring(start, end)).find() && used < MAX_DESCRIPTION_CELLS && i + used < cells.size()
                && !isCourseOrHeading(cells.get(i + used).text()) && !METADATA.matcher(cells.get(i + used).text()).matches()) {
            end = cells.get(i + used).end();
            used++;
        }
        String quote = text.substring(start, end);
        String words = QuoteVerifier.normalizeWhitespace(quote);
        if (start >= end || !SENTENCE_END.matcher(quote).find() || words.split(" ").length < MIN_DESCRIPTION_WORDS || words.length() > MAX_DESCRIPTION) {
            return Optional.empty();
        }
        return Optional.of(new Candidate(ProposalKind.COURSE_DESCRIPTION, new CourseDescription(row.code(), words), pageNumber, quote));
    }

    /** True when nothing else stands on the line where the row ends: a cell after it on that line makes it a table row. */
    private boolean endsItsLine(Row row, Cell last) {
        return row.next() >= cells.size() || text.substring(last.end(), cells.get(row.next()).start()).indexOf('\n') >= 0;
    }

    /** The index of the cell after a line that only says "Description", when one comes before the next course or heading. */
    private Optional<Integer> labelLine(int from) {
        for (int j = from; j < cells.size() && j < from + MAX_LINES_BEFORE_LABEL; j++) {
            String cell = cells.get(j).text();
            if (DESCRIPTION_LABEL_ONLY.matcher(cell).matches()) {
                return Optional.of(j + 1);
            }
            if (isCourseOrHeading(cell)) {
                break;
            }
        }
        return Optional.empty();
    }

    /** A cell that comes between a course heading and its description: the credits, a line of metadata, the label. */
    private static boolean isLead(String cell) {
        return CREDITS_CELL.matcher(cell).matches() || METADATA.matcher(cell).matches() || DESCRIPTION_LABEL_ONLY.matcher(cell).matches();
    }

    private static boolean isCourseOrHeading(String cell) {
        return CODE.matcher(cell).find() || REQUIRED_HEADING.matcher(cell).matches() || CHOOSE_COUNT.matcher(cell).matches()
                || CHOOSE_CREDITS.matcher(cell).matches() || CREDIT_HOURS_GROUP.matcher(cell).matches() || TABLE_HEADER.matcher(cell).matches();
    }
}
