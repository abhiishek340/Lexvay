package com.lexvay.determination;

import java.time.LocalDate;
import java.util.Map;

/**
 * Why a reopened determination was reopened, when the law it cites stopped being in force (LAW-7): the word for it, a recorded legal
 * status that is not final or EXPIRED when the end date passed, and the date it applies from. Wherever a reopened determination is
 * shown, in the register, its CSV, the evidence report and the check of a report, it carries {@link #sentence()}; the signed record
 * itself is unchanged.
 */
public record RuleNoLongerInForce(String status, LocalDate on) {

    private static final Map<String, String> WORD = Map.of("PROPOSED", "Proposed", "SUPERSEDED", "Superseded in law", "REPEALED", "Repealed",
            "WITHDRAWN", "Withdrawn", "UNKNOWN", "Status not recorded", "EXPIRED", "Expired");

    /** "Law cited is no longer in force: Repealed on 2026-12-01". The screens word the date their own way. */
    public String sentence() {
        return "Law cited is no longer in force: " + WORD.getOrDefault(status, status) + " on " + on;
    }
}
