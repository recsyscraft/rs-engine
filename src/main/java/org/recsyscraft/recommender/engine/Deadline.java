package org.recsyscraft.recommender.engine;

import java.util.concurrent.TimeUnit;

/**
 * Cooperative monotonic budget; no timer thread and no synchronous hard interruption.
 */
public final class Deadline {

    private final NanoClock clock;
    private final long start;
    private final long budget;
    private final Deadline parent;

    private Deadline(NanoClock clock, long millis, Deadline parent) {
        if (millis <= 0 || millis > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid budget");
        }

        this.clock = clock;
        this.start = clock.nanoTime();
        this.budget = TimeUnit.MILLISECONDS.toNanos(millis);
        this.parent = parent;
    }

    public static Deadline afterMillis(NanoClock clock, long millis) {
        return new Deadline(clock, millis, null);
    }

    public Deadline child(long millis) {
        return new Deadline(clock, millis, this);
    }

    public long remainingNanos() {
        long remaining = Math.max(0, budget - (clock.nanoTime() - start));

        return parent == null ? remaining : Math.min(remaining, parent.remainingNanos());
    }

    /**
     * Floor for downstream client timeout conversion; 0 means less than one millisecond remains.
     */
    public long remainingMillis() {
        return TimeUnit.NANOSECONDS.toMillis(remainingNanos());
    }

    public void check() {
        if (remainingNanos() == 0) {
            throw new BudgetExceededException();
        }
    }

    public long nanoTime() {
        return clock.nanoTime();
    }
}
