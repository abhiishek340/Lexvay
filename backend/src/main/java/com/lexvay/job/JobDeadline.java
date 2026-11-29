package com.lexvay.job;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * The time the job running on this thread has left (SEC-14). {@link JobRunner} gives every job a deadline and stops waiting for
 * it when the deadline passes; a handler's long loops call {@link #check()} so that work that was given up on does not go on,
 * and does not commit. A thread that is not running a job has no deadline.
 */
public final class JobDeadline {

    private static final ThreadLocal<Long> AT = new ThreadLocal<>();

    private JobDeadline() {
    }

    /** Thrown when the deadline of the job has passed. The job fails: running it again would take as long. */
    public static final class Exceeded extends PermanentJobFailure {

        public Exceeded(String message) {
            super(message);
        }
    }

    /** @throws Exceeded when the job on this thread has passed its deadline */
    public static void check() {
        Long at = AT.get();
        if (at != null && System.nanoTime() - at > 0) {
            throw new Exceeded("The job ran past its deadline and was stopped");
        }
    }

    /** Runs {@code work} with a deadline {@code limit} from now on this thread. */
    public static <T> T runWithin(Duration limit, Supplier<T> work) {
        AT.set(System.nanoTime() + limit.toNanos());
        try {
            return work.get();
        } finally {
            AT.remove();
        }
    }
}
