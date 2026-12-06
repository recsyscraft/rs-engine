package org.recsyscraft.recommender.util;

/**
 * Time conversions that preserve fractional milliseconds.
 */
public final class TimeUtils {

    private TimeUtils() {
    }

    /**
     * Converts nanoseconds to milliseconds without truncating the fractional part.
     */
    public static double nanosToMillis(long nanos) {
        return nanos / 1_000_000.0;
    }
}
