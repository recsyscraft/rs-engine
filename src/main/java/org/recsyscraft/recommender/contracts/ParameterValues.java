package org.recsyscraft.recommender.contracts;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Set;

/**
 * Only immutable, finite JSON scalars may enter published parameter snapshots.
 */
public final class ParameterValues {

    private static final Set<String> RESERVED =
            Set.of("uid", "user_id", "scene", "limit", "exp", "debug", "trace_id", "request_id");

    private ParameterValues() {
    }

    public static void validate(String key, Object value) {
        if (key == null || !key.matches("[A-Za-z0-9_][A-Za-z0-9_.-]*") || RESERVED.contains(key)) {
            throw new IllegalArgumentException("Invalid or reserved parameter: " + key);
        }

        if (value instanceof String || value instanceof Boolean) {
            return;
        }

        if (value instanceof Byte
                || value instanceof Short
                || value instanceof Integer
                || value instanceof Long
                || value instanceof Float
                || value instanceof Double
                || value instanceof BigInteger
                || value instanceof BigDecimal) {
            if (Double.isFinite(((Number) value).doubleValue())) {
                return;
            }
        }

        throw new IllegalArgumentException(
                "Parameter must be a non-null finite JSON scalar: " + key);
    }
}
