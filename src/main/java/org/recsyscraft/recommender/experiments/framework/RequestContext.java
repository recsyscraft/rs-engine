package org.recsyscraft.recommender.experiments.framework;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Abstract request context.
 *
 * <p>Provides parameters and UID without depending on an HTTP framework. Subclasses implement
 * get() and getUid().
 *
 * <p>Includes MurmurHash64A for UID-based traffic allocation, using UTF-8 and a fixed seed for
 * stable buckets across JVMs.
 */
public abstract class RequestContext {

    public RequestContext() {
    }

    /**
     * Returns a request parameter; subclasses must implement this method.
     *
     * @param key        parameter name
     * @param defaultStr fallback value
     * @return parameter value
     */
    public abstract String get(String key, String defaultStr);

    /**
     * Returns a request parameter, defaulting to an empty string.
     */
    public String get(String key) {
        return get(key, "");
    }

    /**
     * Returns the user UID; subclasses must implement this method.
     */
    public abstract String getUid();

    /**
     * MurmurHash64A with seed 97 and little-endian bytes; floorMod maps the hash to a valid
     * bucket.
     *
     * @param uid      input to hash, typically uid + hashSeed
     * @param hashBase number of buckets
     * @return bucket index from 0 through hashBase - 1
     */
    public static int getUidHash(String uid, int hashBase) {
        if (hashBase <= 0) {
            throw new IllegalArgumentException("hashBase must be positive");
        }

        Objects.requireNonNull(uid, "uid");
        byte[] key = uid.getBytes(StandardCharsets.UTF_8);
        int len = key.length;
        final long m = 0xc6a4a7935bd1e995L;
        final int r = 47;
        long seed = 97;
        long h = seed ^ ((long) len * m);
        int pos = 0;
        // Process eight-byte blocks.
        while (pos + 8 <= len) {
            long k = (long) (key[pos] & 0xff) | ((long) (key[pos + 1] & 0xff) << 8) | (
                    (long) (key[pos + 2] & 0xff) << 16) | ((long) (key[pos + 3] & 0xff) << 24) | (
                    (long) (key[pos + 4] & 0xff) << 32) | ((long) (key[pos + 5] & 0xff) << 40) | (
                    (long) (key[pos + 6] & 0xff) << 48) | ((long) (key[pos + 7] & 0xff) << 56);
            pos += 8;
            k *= m;
            k ^= k >>> r;
            k *= m;
            h ^= k;
            h *= m;
        }

        // Process remaining bytes.
        int remaining = len - pos;
        switch (remaining) {
            case 7:
                h ^= (long) (key[pos + 6] & 0xff) << 48;
            case 6:
                h ^= (long) (key[pos + 5] & 0xff) << 40;
            case 5:
                h ^= (long) (key[pos + 4] & 0xff) << 32;
            case 4:
                h ^= (long) (key[pos + 3] & 0xff) << 24;
            case 3:
                h ^= (long) (key[pos + 2] & 0xff) << 16;
            case 2:
                h ^= (long) (key[pos + 1] & 0xff) << 8;
            case 1:
                h ^= (long) (key[pos] & 0xff);
                h *= m;
                break;
            default:
                break;
        }

        h ^= h >>> r;
        h *= m;
        h ^= h >>> r;
        // floorMod handles every signed long, including Long.MIN_VALUE.
        return (int) Math.floorMod(h, (long) hashBase);
    }
}
