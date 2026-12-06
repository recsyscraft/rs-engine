package org.recsyscraft.recommender.engine;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Deep immutable JSON copy. Nested null is allowed; arbitrary Java objects are rejected.
 */
final class NodeConfiguration {

    private NodeConfiguration() {
    }

    static Map<String, Object> freeze(Map<String, Object> config) {
        Map<String, Object> copy = new LinkedHashMap<>();
        config.forEach((key, value) -> {
            if (key == null) {
                throw new IllegalArgumentException("Null node config key");
            }

            copy.put(key, freezeValue(value));
        });

        Object timeout = copy.get("timeout_ms");
        if (copy.containsKey("timeout_ms")) {
            if (!(timeout instanceof Number)) {
                throw new IllegalArgumentException("timeout_ms must be a positive integer");
            }

            int count;
            try {
                count = new BigDecimal(timeout.toString()).intValueExact();
            } catch (ArithmeticException e) {
                throw new IllegalArgumentException("Invalid timeout_ms", e);
            }

            if (count <= 0 || timeout instanceof Float || timeout instanceof Double
                    || timeout instanceof BigDecimal) {
                throw new IllegalArgumentException("timeout_ms must be a positive JSON integer");
            }
        }

        return Collections.unmodifiableMap(copy);
    }

    private static Object freezeValue(Object value) {
        if (value == null || value instanceof String || value instanceof Boolean) {
            return value;
        }

        if (value instanceof Byte || value instanceof Short || value instanceof Integer
                || value instanceof Long || value instanceof Float || value instanceof Double
                || value instanceof BigInteger || value instanceof BigDecimal) {
            if (!Double.isFinite(((Number) value).doubleValue())) {
                throw new IllegalArgumentException("Non-finite node config number");
            }

            return value;
        }

        if (value instanceof Map<?, ?>) {
            Map<String, Object> copy = new LinkedHashMap<>();
            ((Map<?, ?>) value).forEach((key, child) -> {
                if (!(key instanceof String)) {
                    throw new IllegalArgumentException("Node config keys must be strings");
                }

                copy.put((String) key, freezeValue(child));
            });

            return Collections.unmodifiableMap(copy);
        }

        if (value instanceof List<?>) {
            List<Object> copy = new ArrayList<>();
            ((List<?>) value).forEach(child -> copy.add(freezeValue(child)));

            return Collections.unmodifiableList(copy);
        }

        throw new IllegalArgumentException("Node config must contain only JSON values");
    }
}
