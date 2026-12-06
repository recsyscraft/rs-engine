package org.recsyscraft.recommender.experiments.framework;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

class RequestContextHashTest {

    private static final BigInteger MODULUS = BigInteger.ONE.shiftLeft(64);
    private static final BigInteger MASK = MODULUS.subtract(BigInteger.ONE);
    private static final BigInteger MULTIPLIER = new BigInteger("c6a4a7935bd1e995", 16);

    // Independent arbitrary-precision implementation of 64-bit wraparound arithmetic.
    private int reference(String value, int base) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        BigInteger hash =
                BigInteger.valueOf(97)
                        .xor(BigInteger.valueOf(bytes.length).multiply(MULTIPLIER).and(MASK));
        int offset = 0;
        while (offset + 8 <= bytes.length) {
            BigInteger block = BigInteger.ZERO;
            for (int i = 0; i < 8; i++) {
                block = block.or(BigInteger.valueOf(bytes[offset + i] & 255).shiftLeft(8 * i));
            }

            block = block.multiply(MULTIPLIER).and(MASK);
            block = block.xor(block.shiftRight(47));
            block = block.multiply(MULTIPLIER).and(MASK);
            hash = hash.xor(block).multiply(MULTIPLIER).and(MASK);
            offset += 8;
        }

        if (offset < bytes.length) {
            BigInteger tail = BigInteger.ZERO;
            for (int i = offset; i < bytes.length; i++) {
                tail = tail.or(BigInteger.valueOf(bytes[i] & 255).shiftLeft(8 * (i - offset)));
            }

            hash = hash.xor(tail).multiply(MULTIPLIER).and(MASK);
        }

        hash = hash.xor(hash.shiftRight(47));
        hash = hash.multiply(MULTIPLIER).and(MASK);
        hash = hash.xor(hash.shiftRight(47));
        if (hash.testBit(63)) {
            hash = hash.subtract(MODULUS);
        }

        return hash.mod(BigInteger.valueOf(base)).intValue();
    }

    @Test
    void matchesReferenceAcrossEveryBlockAndTailLength() {
        for (int length = 0; length <= 40; length++) {
            String value = "abcdefghijklmnopqrstuvwxyz0123456789ABCDE".substring(0, length);
            for (int base : new int[] {1, 2, 3, 100, 1000, Integer.MAX_VALUE}) {
                assertEquals(
                        reference(value, base),
                        RequestContext.getUidHash(value, base),
                        value + "/" + base);
            }
        }
    }

    @Test
    void unicodeUsesUtf8AndHashesDeterministically() {
        for (String value :
                Arrays.asList("", "????", "??\uD83D\uDE00", "?", "e\u0301", "a\u0000b")) {
            int bucket = RequestContext.getUidHash(value, 1000);
            assertEquals(reference(value, 1000), bucket);
            assertEquals(bucket, RequestContext.getUidHash(value, 1000));
        }
    }

    @Test
    void everyBucketIsWithinRangeAndDistributionHasNoGrossSkew() {
        int[] counts = new int[100];
        for (int i = 0; i < 10000; i++) {
            int bucket = RequestContext.getUidHash("user-" + i + "algo_seed", counts.length);
            assertTrue(bucket >= 0 && bucket < counts.length);
            counts[bucket]++;
        }

        for (int count : counts) {
            assertTrue(count > 40 && count < 170, "bucket count=" + count);
        }
    }

    @Test
    void rejectsInvalidInputs() {
        assertThrows(IllegalArgumentException.class, () -> RequestContext.getUidHash("user", 0));
        assertThrows(IllegalArgumentException.class, () -> RequestContext.getUidHash("user", -1));
        assertThrows(NullPointerException.class, () -> RequestContext.getUidHash(null, 100));
    }
}
