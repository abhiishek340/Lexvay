package com.lexvay.determination.register;

import java.time.LocalDate;

/**
 * Why a reopened determination was reopened, when the law it cites stopped being in force (LAW-7): the word for it, a recorded legal
 * status that is not final or EXPIRED when the end date passed, and the date it applies from. The register shows it beside the
 * reopened record; the signed record itself is unchanged.
 */
public record RuleNoLongerInForce(String status, LocalDate on) {
}
