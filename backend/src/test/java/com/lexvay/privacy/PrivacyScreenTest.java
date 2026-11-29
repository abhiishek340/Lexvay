package com.lexvay.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Every rule of the screen, what it must catch and what it must leave alone (PRIV-1). The texts are fictional. */
class PrivacyScreenTest {

    static final PrivacySettings TENANT = new PrivacySettings(List.of("U#######", "A@#####"), List.of("example.edu"));

    final PrivacyScreen screen = new PrivacyScreen();

    private java.util.Set<ScreenCode> screen(String text) {
        return screen.screen(List.of(text), TENANT);
    }

    static Stream<org.junit.jupiter.params.provider.Arguments> caught() {
        return Stream.of(
                of(ScreenCode.SSN_SHAPE, "Applicant record: Taylor Brooks, SSN 219-09-9999, placed at the clinic."),
                of(ScreenCode.SSN_SHAPE, "Number on file 219 09 9999."),
                of(ScreenCode.DATE_OF_BIRTH, "Intake form. Date of birth: 04/12/2001"),
                of(ScreenCode.DATE_OF_BIRTH, "DOB 2001-04-12"),
                of(ScreenCode.DATE_OF_BIRTH, "D.O.B.: March 3, 1999"),
                of(ScreenCode.DATE_OF_BIRTH, "The trainee was born on 12 April 1998 in Ogden."),
                of(ScreenCode.STUDENT_ID_PATTERN, "Counselor trainee U1234567 completed the site visit."),
                of(ScreenCode.STUDENT_ID_PATTERN, "Record for ID AB12345 attached."),
                of(ScreenCode.NON_STAFF_EMAIL, "Questions to trainee.gmail@gmail.com."),
                of(ScreenCode.NON_STAFF_EMAIL, "Site contact: pat@clinic.example.org"),
                of(ScreenCode.ROSTER_HEADING, "COUN 650 Section A\nStudent   Grade   Hours completed\nrows follow"),
                of(ScreenCode.ROSTER_HEADING, "Student Name | Final Grade"),
                of(ScreenCode.ROSTER_HEADING, "Course roster for Fall"),
                of(ScreenCode.ROSTER_HEADING, "Gradebook"),
                of(ScreenCode.SIGNED_EVALUATION_BLOCK, "Practicum Evaluation of Jennifer Alvarez\nRating: 4"),
                of(ScreenCode.SIGNED_EVALUATION_BLOCK, "Supervisor signature: Daniel Reyes   Date: 09/30/2026"),
                of(ScreenCode.SIGNED_EVALUATION_BLOCK, "Signed (supervisor): Priya Nair, dated 9 Oct 2026"),
                of(ScreenCode.MANY_PERSON_NAMES, "Teaching assistants this fall: Maria Lopez, Daniel Reyes, Priya Nair."),
                of(ScreenCode.MANY_PERSON_NAMES, "Advisees\nAlvarez, Jennifer\nBrooks, Taylor\nNair, Priya\n"),
                of(ScreenCode.MANY_PERSON_NAMES, String.join("\n", "Maria Lopez", "Daniel Reyes", "Priya Nair", "Ethan Brooks",
                        "Jennifer Alvarez", "Samuel Okafor", "Hannah Kim", "Carlos Mendez")));
    }

    private static org.junit.jupiter.params.provider.Arguments of(ScreenCode code, String text) {
        return org.junit.jupiter.params.provider.Arguments.of(code, text);
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("caught")
    void aRuleFiresOnTextOfItsShape(ScreenCode code, String text) {
        assertThat(screen(text)).contains(code);
    }

    static Stream<String> passed() {
        return Stream.of(
                "COUN 601 Foundations of Counseling. Instructor: Dr. Jennifer Alvarez, Ph.D., jalvarez@example.edu, office hours Tuesday 2 to 4.",
                "Instructor email: advising@mail.example.edu",
                "Carl Rogers (born January 8, 1902) developed person-centered therapy; Sigmund Freud was born May 6, 1856.",
                "Students will describe the evaluation of student learning and report hours completed in the practicum log.",
                "Student Learning Outcomes\nEvaluation of Student Progress\nGrade appeals follow the university policy.",
                "Student Name | Date | Hours | Supervisor\n(blank hour log template)",
                "Supervisor signature: ______________   Date: ____________",
                "Corey, G. (2017). Theory and practice of counseling. Cengage. Yalom, I. (2020). Existential psychotherapy.",
                "Total credits: 60. Call 801-555-0100 for the registrar. Section 123-456. Code 12-34-5678 is a form number.",
                "Textbook: Lexington Hall Press, edition 4, ISBN 978-1-23456-789-0.",
                "Faculty: Dr. Maria Lopez, Dr. Daniel Reyes, Prof. Priya Nair, Ethan Brooks, Ph.D., Hannah Kim, LPC, Carlos Mendez, LMFT.",
                "The practicum site supervisor must hold a license. A cohort of students enrolled each fall meets weekly.");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("passed")
    void curriculumTextPasses(String text) {
        assertThat(screen(text)).isEmpty();
    }

    @Test
    void withNoStaffDomainEveryEmailAddressIsNotStaff() {
        assertThat(screen.screen(List.of("Contact jalvarez@example.edu"), PrivacySettings.NONE)).containsExactly(ScreenCode.NON_STAFF_EMAIL);
    }

    @Test
    void aStaffDomainCoversItsSubdomains() {
        assertThat(screen("Contact advising@counseling.example.edu")).isEmpty();
        assertThat(screen("Contact advising@notexample.edu")).containsExactly(ScreenCode.NON_STAFF_EMAIL);
    }

    @Test
    void aTenantWithoutMasksHasNoStudentIdRule() {
        assertThat(screen.screen(List.of("Trainee U1234567"), new PrivacySettings(List.of(), List.of("example.edu")))).isEmpty();
    }

    @Test
    void aBirthYearBeforeAnyStudentIsNotADateOfBirth() {
        assertThat(screen("Piaget was born on 9 August 1896.")).isEmpty();
        assertThat(screen("Dr. Chen was born on 9 August 1961 in Provo.")).contains(ScreenCode.DATE_OF_BIRTH);
    }

    @Test
    void theRulesReportEveryCodeThatFiredOnAnyPage() {
        assertThat(screen.screen(List.of("Plain page.", "Date of birth: 04/12/2001", "SSN 219-09-9999"), TENANT))
                .containsExactly(ScreenCode.SSN_SHAPE, ScreenCode.DATE_OF_BIRTH);
    }

    @Test
    void aSocialSecurityShapeNeedsAValidAreaGroupAndSerial() {
        assertThat(screen("000-12-3456 and 666-12-3456 and 900-12-3456 and 123-00-4567 and 123-45-0000")).isEmpty();
    }

    /** The fictional documents of the seed, the evaluations and the end-to-end suite are curriculum; none may be held, or the product would hold its own evidence. */
    @Test
    void theFictionalCorpusPasses() throws IOException {
        for (String dir : List.of("../seed/docs", "../eval/retrieval/docs", "../docs/samples/academic-export/docs", "../frontend/e2e/fixtures/docs")) {
            try (Stream<Path> files = Files.list(Path.of(dir))) {
                for (Path file : files.filter(f -> f.toString().endsWith(".md") || f.toString().endsWith(".txt")).toList()) {
                    assertThat(screen.screen(List.of(Files.readString(file)), TENANT)).as(file.toString()).isEmpty();
                }
            }
        }
        assertThat(screen.screen(List.of(Files.readString(Path.of("../frontend/e2e/fixtures/catalog-degree-plan.txt"))), TENANT)).isEmpty();
    }

    @Test
    void settingsAreCheckedAndNormalised() {
        var settings = PrivacySettings.validated(List.of("U#######", "U#######"), List.of(" Example.EDU ", "example.edu"));
        assertThat(settings.studentIdMasks()).containsExactly("U#######");
        assertThat(settings.staffEmailDomains()).containsExactly("example.edu");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> PrivacySettings.validated(List.of("(a+)+#####"), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> PrivacySettings.validated(List.of("U##"), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> PrivacySettings.validated(List.of(), List.of("localhost")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
