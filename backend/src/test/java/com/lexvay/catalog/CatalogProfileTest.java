package com.lexvay.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.lexvay.catalog.ProposalPayload.ChoiceGroup;
import com.lexvay.catalog.ProposalPayload.CourseDescription;
import com.lexvay.catalog.ProposalPayload.Hours;
import com.lexvay.catalog.ProposalPayload.RequiredCourse;
import com.lexvay.catalog.ProposalPayload.TotalCredits;
import com.lexvay.document.DocumentKind;
import com.lexvay.document.DocumentPage;
import com.lexvay.pathway.GroupKind;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * The reader on each shape of catalog page (AC-3, D-607): a requirements table, a "choose" block, a credits range, a missing
 * credits column, the sentences about the program, and the layout of a text layer. No database, no model, no network.
 */
class CatalogProfileTest {

    final ModernCatalogProfile profile = new ModernCatalogProfile();

    private List<Candidate> read(String fixture) {
        return profile.profile(CatalogFixtures.pages(fixture));
    }

    private static List<RequiredCourse> required(List<Candidate> candidates) {
        return candidates.stream().filter(c -> c.kind() == ProposalKind.REQUIRED_COURSE).map(c -> (RequiredCourse) c.payload()).toList();
    }

    private static <T extends ProposalPayload> Optional<T> only(List<Candidate> candidates, ProposalKind kind, Class<T> type) {
        List<T> found = candidates.stream().filter(c -> c.kind() == kind).map(c -> type.cast(c.payload())).toList();
        assertThat(found).as(kind.name()).hasSizeLessThanOrEqualTo(1);
        return found.stream().findFirst();
    }

    @Test
    void everyFixtureSaysItIsSynthetic() {
        for (String name : List.of("program-page.html", "course-pages.html", "no-credits-column.html", "degree-plan.txt",
                "department-requirements.html", "handbook-text-layer.txt", "catalog-course-page.html")) {
            assertThat(new String(CatalogFixtures.bytes(name), java.nio.charset.StandardCharsets.UTF_8)).as(name).contains(CatalogFixtures.SYNTHETIC);
        }
    }

    @Test
    void aProfileHandlesDegreePlansAndHandbooksOnly() {
        assertThat(profile.handles(CatalogFixtures.document(DocumentKind.DEGREE_PLAN))).isTrue();
        assertThat(profile.handles(CatalogFixtures.document(DocumentKind.HANDBOOK))).isTrue();
        assertThat(profile.handles(CatalogFixtures.document(DocumentKind.SYLLABUS))).isFalse();
        assertThat(profile.handles(CatalogFixtures.document(DocumentKind.ACCREDITATION))).isFalse();
    }

    @Test
    void aRequirementsTableGivesOneRequiredCoursePerRowWithItsTitleAndCredits() {
        var courses = required(read("program-page.html"));

        assertThat(courses).extracting(RequiredCourse::code).containsExactly("COUN 601", "COUN 602", "COUN 610", "COUN 660");
        assertThat(courses.get(0).title()).isEqualTo("Foundations of Practice");
        assertThat(courses.get(0).credits().isExactly(new BigDecimal("3"))).isTrue();
        assertThat(courses.get(3).credits().isExactly(new BigDecimal("9"))).isTrue();
    }

    @Test
    void aCreditsRangeIsKeptAsARangeAndNeverAveraged() {
        RequiredCourse lab = required(read("program-page.html")).get(2);

        assertThat(lab.code()).isEqualTo("COUN 610");
        assertThat(lab.credits().isRange()).isTrue();
        assertThat(lab.credits().min()).isEqualByComparingTo("3");
        assertThat(lab.credits().max()).isEqualByComparingTo("4");
        assertThat(lab.credits().isExactly(new BigDecimal("3.5"))).isFalse();
    }

    @Test
    void aChooseBlockIsOneGroupWithItsCountAndItsMembers() {
        var group = only(read("program-page.html"), ProposalKind.CHOICE_GROUP, ChoiceGroup.class).orElseThrow();

        assertThat(group.label()).isEqualTo("Choose 2 of the following");
        assertThat(group.rule()).isEqualTo(GroupKind.CHOOSE_COUNT);
        assertThat(group.minCount()).isEqualTo(2);
        assertThat(group.minCredits()).isNull();
        assertThat(group.members()).extracting(ProposalPayload.Member::code).containsExactly("COUN 645", "COUN 650", "COUN 655");
        assertThat(group.members().get(1).title()).isEqualTo("Addictions Practice");
    }

    @Test
    void aTableWithoutACreditsColumnGivesNoCourse() {
        var candidates = read("no-credits-column.html");

        assertThat(candidates).noneMatch(c -> c.kind() == ProposalKind.REQUIRED_COURSE);
    }

    @Test
    void theSentencesAboutTheProgramGiveTheTotalAndTheHours() {
        var candidates = read("program-page.html");

        assertThat(only(candidates, ProposalKind.PROGRAM_TOTAL_CREDITS, TotalCredits.class).orElseThrow().credits()).isEqualByComparingTo("60");
        assertThat(only(candidates, ProposalKind.PRACTICUM_HOURS, Hours.class).orElseThrow().hours()).isEqualByComparingTo("100");
        assertThat(only(candidates, ProposalKind.INTERNSHIP_HOURS, Hours.class).orElseThrow().hours()).isEqualByComparingTo("600");
    }

    @Test
    void aCourseHeadingGivesItsDescriptionAfterTheCreditsAndTheMetadata() {
        var descriptions = read("course-pages.html").stream().filter(c -> c.kind() == ProposalKind.COURSE_DESCRIPTION)
                .map(c -> (CourseDescription) c.payload()).toList();

        assertThat(descriptions).extracting(CourseDescription::code).containsExactly("COUN 601", "COUN 602");
        assertThat(descriptions.get(0).text()).startsWith("Introduces the history, ethics and methods").endsWith("short written exercises.");
        assertThat(descriptions.get(1).text()).startsWith("Examines professional codes").doesNotContain("Description:");
    }

    @Test
    void aCourseHeadingWithoutAParagraphGivesNoDescription() {
        assertThat(read("course-pages.html")).noneMatch(c -> c.kind() == ProposalKind.COURSE_DESCRIPTION
                && ((CourseDescription) c.payload()).code().equals("COUN 650"));
    }

    @Test
    void aTextLayerWithBarsTabsUnitsAndParenthesesReadsLikeATable() {
        var candidates = read("degree-plan.txt");

        assertThat(required(candidates)).extracting(RequiredCourse::code).containsExactly("COUN 601", "COUN 602", "COUN 610", "COUN 620");
        assertThat(required(candidates).get(1).credits().isExactly(new BigDecimal("3"))).isTrue();
        assertThat(required(candidates).get(2).credits().isRange()).isTrue();
        assertThat(required(candidates).get(2).title()).isEqualTo("Clinical Skills Laboratory");
        assertThat(required(candidates).get(3).title()).isEqualTo("Assessment in Practice");
    }

    @Test
    void aNumberThatOnlyEndsATitleIsNotTakenAsCredits() {
        assertThat(required(read("degree-plan.txt"))).extracting(RequiredCourse::code).doesNotContain("COUN 630");
    }

    @Test
    void aChooseCreditsBlockIsOneGroupWithItsMinimumInCredits() {
        var group = only(read("degree-plan.txt"), ProposalKind.CHOICE_GROUP, ChoiceGroup.class).orElseThrow();

        assertThat(group.rule()).isEqualTo(GroupKind.CHOOSE_CREDITS);
        assertThat(group.minCredits()).isEqualByComparingTo("6");
        assertThat(group.minCount()).isNull();
        assertThat(group.members()).extracting(ProposalPayload.Member::code).containsExactly("COUN 645", "COUN 650", "COUN 655");
    }

    @Test
    void hoursAreReadFromHoursOnlyAndNotFromCreditHours() {
        var candidates = read("degree-plan.txt");

        assertThat(only(candidates, ProposalKind.PRACTICUM_HOURS, Hours.class).orElseThrow().hours()).isEqualByComparingTo("100");
        assertThat(only(candidates, ProposalKind.INTERNSHIP_HOURS, Hours.class).orElseThrow().hours()).isEqualByComparingTo("600");
        assertThat(only(candidates, ProposalKind.PROGRAM_TOTAL_CREDITS, TotalCredits.class).orElseThrow().credits()).isEqualByComparingTo("60");
    }

    @Test
    void aRangeOfHoursOrOfTotalCreditsGivesNoFact() {
        var candidates = profile.profile(CatalogFixtures.pagesOf("""
                Total credits: 60-63
                The program requires a total of 60 to 63 semester credit hours.
                The practicum is 100 to 150 hours.
                Internship: 500-600 hours.
                """));

        assertThat(candidates).isEmpty();
    }

    @Test
    void aRowUnderNoRequiredHeadingIsNotARequiredCourse() {
        var candidates = profile.profile(CatalogFixtures.pagesOf("""
                Sample plan of study
                COUN 601 | Foundations of Practice | 3
                COUN 602 | Ethics and Professional Identity | 3
                """));

        assertThat(candidates).isEmpty();
    }

    @Test
    void aGroupThatAsksForMoreCoursesThanTheTableListsIsNotProposed() {
        var candidates = profile.profile(CatalogFixtures.pagesOf("""
                Choose 3 of the following:
                COUN 645 | Group Methods | 3
                COUN 650 | Addictions Practice | 3
                """));

        assertThat(candidates).isEmpty();
    }

    // AC-3b: what a real department page, a handbook text layer and a catalog course page look like (D-726 to D-730).

    private static List<ChoiceGroup> groups(List<Candidate> candidates) {
        return candidates.stream().filter(c -> c.kind() == ProposalKind.CHOICE_GROUP).map(c -> (ChoiceGroup) c.payload()).toList();
    }

    @Test
    void aHeadingWithItsHoursOverAListOfCoursesIsAGroupOfCreditsAndTheCoursesKeepNoCredits() {
        var groups = groups(read("department-requirements.html"));

        assertThat(groups).extracting(ChoiceGroup::label).containsExactly("Statistics and Research Design (3 Hours Required)",
                "Assessment and Measurement (6 Hours Required)", "Developmental Theory (6 Hours Required)", "Counseling Theory and Practice (9 Hours)");
        assertThat(groups).allSatisfy(g -> {
            assertThat(g.rule()).isEqualTo(GroupKind.CHOOSE_CREDITS);
            assertThat(g.minCount()).isNull();
            assertThat(g.members()).allSatisfy(m -> assertThat(m.credits()).isNull());
        });
        assertThat(groups).extracting(ChoiceGroup::minCredits).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("3"), new BigDecimal("6"), new BigDecimal("6"), new BigDecimal("9"));
        assertThat(groups.get(2).members()).extracting(ProposalPayload.Member::title)
                .containsExactly("Career Development and Assessment", "Life Span: Early to Late Adulthood");
    }

    @Test
    void aSubjectWrittenAsTwoWordsIsOneSubject() {
        var groups = groups(read("department-requirements.html"));

        assertThat(groups.get(0).members()).extracting(ProposalPayload.Member::code).containsExactly("ACPR 6010");
        assertThat(groups.get(2).members()).extracting(ProposalPayload.Member::code).containsExactly("ACPR 6330", "ACPR 6051");
    }

    @Test
    void aHeadingWithoutHoursOpensNoGroupAndASequenceTableIsNotRead() {
        var candidates = read("department-requirements.html");

        assertThat(groups(candidates)).flatExtracting(ChoiceGroup::members).extracting(ProposalPayload.Member::code)
                .doesNotContain("ACPR 6960", "ACPR 6250", "ACPR 6820", "ACPR 6910");
        assertThat(required(candidates)).isEmpty();
    }

    @Test
    void aGroupThatALineWhichIsNotAHeadingInterruptedIsNotProposedBecauseItWasReadInPart() {
        var candidates = read("department-requirements.html");

        assertThat(groups(candidates)).extracting(ChoiceGroup::label).doesNotContain("Specialization Requirements (4 Hours)");
        assertThat(groups(candidates)).flatExtracting(ChoiceGroup::members).extracting(ProposalPayload.Member::code).doesNotContain("ACPR 6820", "ACPR 6961");
    }

    @Test
    void aBlockOfCreditsThatRunsToTheEndOfThePageIsNotProposedBecauseTheNextPageMayGoOn() {
        var open = profile.profile(CatalogFixtures.pagesOf("""
                Counseling Theory and Practice (9 Hours)
                ACPR 6200
                Counseling Theories
                ACPR 6210
                Counseling Skill
                """));
        var closed = profile.profile(CatalogFixtures.pagesOf("""
                Counseling Theory and Practice (9 Hours)
                ACPR 6200
                Counseling Theories
                ACPR 6210
                Counseling Skill
                Comprehensive Exam
                """));

        assertThat(groups(open)).isEmpty();
        assertThat(groups(closed)).hasSize(1);
        assertThat(groups(closed).get(0).members()).extracting(ProposalPayload.Member::code).containsExactly("ACPR 6200", "ACPR 6210");
    }

    @Test
    void aSentenceThatEndsInHoursInParenthesesIsNotAGroup() {
        var candidates = profile.profile(CatalogFixtures.pagesOf("""
                Core Requirements
                Students complete core courses (18 Hours); then a thesis (6 Hours)
                COUN 601 | Foundations of Practice
                """));

        assertThat(groups(candidates)).isEmpty();
    }

    @Test
    void theTotalIsReadFromAnEqualsSignAndFromHoursOfGraduateWork() {
        var equals = profile.profile(CatalogFixtures.pagesOf("Total credits = 60"));
        var graduateWork = profile.profile(CatalogFixtures.pagesOf("The degree is for a total of 60hours of graduate work; and an exam."));
        var forTheProgram = profile.profile(CatalogFixtures.pagesOf("Completed 60 hours for the program in three years"));

        for (var candidates : List.of(equals, graduateWork, forTheProgram)) {
            assertThat(only(candidates, ProposalKind.PROGRAM_TOTAL_CREDITS, TotalCredits.class).orElseThrow().credits()).isEqualByComparingTo("60");
        }
    }

    @Test
    void hoursThatCoverThePracticumAndTheInternshipTogetherAreNeitherOnesHours() {
        for (String page : List.of("Completed 800 hours Practicum & Internship (350 hours must be direct service)",
                "Practicum and Internship: 800 hours", "An 800 hour internship and practicum is required.",
                "800-clock hour supervised counseling experience (combined practicum and internship).")) {
            assertThat(profile.profile(CatalogFixtures.pagesOf(page))).as(page).isEmpty();
        }
        var separate = profile.profile(CatalogFixtures.pagesOf("Practicum: 100 hours. Internship: 600 hours."));
        assertThat(only(separate, ProposalKind.PRACTICUM_HOURS, Hours.class).orElseThrow().hours()).isEqualByComparingTo("100");
        assertThat(only(separate, ProposalKind.INTERNSHIP_HOURS, Hours.class).orElseThrow().hours()).isEqualByComparingTo("600");
    }

    @Test
    void aDepartmentPageGivesItsTotalAndNoHoursAndNoDescription() {
        var candidates = read("department-requirements.html");

        assertThat(only(candidates, ProposalKind.PROGRAM_TOTAL_CREDITS, TotalCredits.class).orElseThrow().credits()).isEqualByComparingTo("60");
        assertThat(candidates).noneMatch(c -> c.kind() == ProposalKind.PRACTICUM_HOURS || c.kind() == ProposalKind.INTERNSHIP_HOURS
                || c.kind() == ProposalKind.COURSE_DESCRIPTION);
    }

    @Test
    void aTextLayerTableAndTheSentencesAfterItGiveNoDescription() {
        var candidates = read("handbook-text-layer.txt");

        assertThat(candidates).noneMatch(c -> c.kind() == ProposalKind.COURSE_DESCRIPTION);
        assertThat(candidates).noneMatch(c -> c.kind() == ProposalKind.PRACTICUM_HOURS || c.kind() == ProposalKind.INTERNSHIP_HOURS);
        assertThat(only(candidates, ProposalKind.PROGRAM_TOTAL_CREDITS, TotalCredits.class).orElseThrow().credits()).isEqualByComparingTo("60");
    }

    @Test
    void aTableRowThatSharesItsLineWithAnotherColumnHasNoDescription() {
        var candidates = profile.profile(CatalogFixtures.pagesOf("""
                COUN 601 | Foundations of Practice | 3 | Fall
                Take the comprehensive exam in the final academic year of the program.
                """));

        assertThat(candidates).isEmpty();
    }

    @Test
    void aCatalogCourseHeadingWithCreditsInParenthesesGivesTheParagraphAfterItsDescriptionLabel() {
        var descriptions = read("catalog-course-page.html").stream().filter(c -> c.kind() == ProposalKind.COURSE_DESCRIPTION)
                .map(c -> (CourseDescription) c.payload()).toList();

        assertThat(descriptions).hasSize(1);
        assertThat(descriptions.get(0).code()).isEqualTo("ACPR 6010");
        assertThat(descriptions.get(0).text()).startsWith("Gives basic knowledge of descriptive").endsWith("used only in tests.");
    }

    @Test
    void aDescriptionWrappedOverManyLinesIsReadWhole() {
        String wrapped = String.join("\n", "COUN 601 - Foundations of Practice (3 cr)", "Description",
                "Introduces the history, ethics and methods of applied counseling practice through", "case discussion and short written exercises. It covers the",
                "ways a practitioner documents a decision, the limits of confidentiality, the duty to", "warn, and the habits of reflective supervision. Students read",
                "short excerpts, write two papers, and lead one discussion on a case of their own", "choosing, so that the course ends with a record of their own practice.");

        var descriptions = profile.profile(CatalogFixtures.pagesOf(wrapped)).stream().filter(c -> c.kind() == ProposalKind.COURSE_DESCRIPTION).toList();

        assertThat(descriptions).hasSize(1);
        assertThat(((CourseDescription) descriptions.get(0).payload()).text()).endsWith("their own practice.");
    }

    @Test
    void theSamePageGivesTheSameCandidatesInTheSameOrder() {
        List<DocumentPage> pages = CatalogFixtures.pages("program-page.html");

        assertThat(profile.profile(pages)).isEqualTo(profile.profile(pages));
    }

    /** SEC-4: a cell far longer than any title, of blanks and separators, once took the row patterns time quadratic in its length. */
    @Test
    void aHostileCellIsReadInTimeProportionalToItsLength() {
        String blanks = "Required courses\nCOUN 601 Foundations" + " ".repeat(80_000) + "x\n";
        String separators = "Required courses\nCOUN 602 Foundations" + ", ".repeat(40_000) + "x\n";

        assertTimeoutPreemptively(Duration.ofSeconds(3), () -> {
            assertThat(profile.profile(CatalogFixtures.pagesOf(blanks))).isEmpty();
            assertThat(profile.profile(CatalogFixtures.pagesOf(separators))).isEmpty();
        });
    }

    @Test
    void aTitleOfTheLongestSizeWithItsCreditsStillMakesARow() {
        String title = "Fictional " + "a".repeat(190);
        var courses = required(profile.profile(CatalogFixtures.pagesOf("Required courses\nCOUN 601 " + title + " (3 credits)\n")));

        assertThat(courses).singleElement().satisfies(c -> {
            assertThat(c.title()).isEqualTo(title);
            assertThat(c.credits().min()).isEqualByComparingTo("3");
        });
    }
}
