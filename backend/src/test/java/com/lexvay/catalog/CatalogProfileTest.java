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
        for (String name : List.of("program-page.html", "course-pages.html", "no-credits-column.html", "degree-plan.txt")) {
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
