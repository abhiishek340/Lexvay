package com.lexvay.privacy;

/**
 * Why a text looks like student data. The code names the rule, never what matched (product rule 8): it is what an
 * audit entry, a held document and a 400 response carry.
 */
public enum ScreenCode {
    /** Three groups of digits in the shape of a United States Social Security number. */
    SSN_SHAPE,
    /** A birth date after "DOB", "date of birth" or "born". */
    DATE_OF_BIRTH,
    /** A string that has the shape of one of the tenant's student-ID masks. */
    STUDENT_ID_PATTERN,
    /** An email address outside the tenant's staff domains. */
    NON_STAFF_EMAIL,
    /** A roster or a table heading with a student column and a grade or hours-completed column. */
    ROSTER_HEADING,
    /** "Evaluation of" a named person, or a signature line with a name and a date filled in. */
    SIGNED_EVALUATION_BLOCK,
    /** Several distinct personal names on one page. */
    MANY_PERSON_NAMES
}
