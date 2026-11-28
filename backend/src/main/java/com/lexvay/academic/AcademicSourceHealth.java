package com.lexvay.academic;

import java.time.OffsetDateTime;

/**
 * Whether the exports of an academic source are arriving and being applied, computed when it is read and never stored
 * (AC-2c, D-680). It is modelled on {@code SourceHealth} and says nothing about the programs or the law. Health describes what
 * has been read, never how long the source has existed, so a source that has never synced successfully is NOT_SYNCED however
 * new it is (FIX-11, D-661). When several apply the first of FAILING, NOT_SYNCED, STALE is shown.
 */
public enum AcademicSourceHealth {
    /** An export was applied within twice the schedule, and no sync has failed since. */
    CURRENT,
    /** No sync has succeeded yet. */
    NOT_SYNCED,
    /** The last success is older than twice the schedule. */
    STALE,
    /** A sync has failed since the last success. */
    FAILING;

    /**
     * What the health of one source is computed from. {@code lastSuccessAt} is null until a sync succeeds. A failure is
     * recorded only after the job gave up (D-603), so one failure is enough: the threshold of three that
     * {@code SourceHealth} uses counts fetches the monitor retries itself.
     */
    public record Facts(int consecutiveFailures, OffsetDateTime lastSuccessAt, int scheduleMinutes) {
    }

    public static AcademicSourceHealth of(Facts facts, OffsetDateTime now) {
        if (facts.consecutiveFailures() > 0) {
            return FAILING;
        }
        if (facts.lastSuccessAt() == null) {
            return NOT_SYNCED;
        }
        return facts.lastSuccessAt().plusMinutes(2L * facts.scheduleMinutes()).isBefore(now) ? STALE : CURRENT;
    }
}
