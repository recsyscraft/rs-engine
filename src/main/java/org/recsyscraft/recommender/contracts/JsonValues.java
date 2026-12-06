package org.recsyscraft.recommender.contracts;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Copies a finite JSON tree without exposing mutable containers or arbitrary Java objects.
 */
public final class JsonValues {

    private JsonValues() {
    }

    public static Object copyValue(Object value) {
        return freeze(value, Collections.newSetFromMap(new IdentityHashMap<>()), 0);
    }

    public static Map<String, Object> freezeMap(Map<String, ?> values) {
        Map<String, Object> copy = new LinkedHashMap<>();
        values.forEach((key, value) -> {
            if (key == null) {
                throw new IllegalArgumentException("Null JSON key");
            }

            copy.put(key, freeze(value, Collections.newSetFromMap(new IdentityHashMap<>()), 0));
        });

        return Collections.unmodifiableMap(copy);
    }

    private static Object freeze(Object value, Set<Object> ancestors, int depth) {
        if (depth > 64) {
            throw new IllegalArgumentException("JSON tree is too deep");
        }

        if (value == null || value instanceof String || value instanceof Boolean) {
            return value;
        }

        if (value instanceof Byte || value instanceof Short || value instanceof Integer
                || value instanceof Long || value instanceof Float || value instanceof Double
                || value instanceof BigDecimal || value instanceof BigInteger) {
            if (!Double.isFinite(((Number) value).doubleValue())) {
                throw new IllegalArgumentException("Non-finite JSON number");
            }

            return value;
        }

        if (value instanceof Map<?, ?>) {
            if (!ancestors.add(value)) {
                throw new IllegalArgumentException("Cyclic JSON tree");
            }

            Map<String, Object> copy = new LinkedHashMap<>();
            ((Map<?, ?>) value).forEach((key, child) -> {
                if (!(key instanceof String)) {
                    throw new IllegalArgumentException("Non-string JSON key");
                }

                copy.put((String) key, freeze(child, ancestors, depth + 1));
            });
            ancestors.remove(value);

            return Collections.unmodifiableMap(copy);
        }

        if (value instanceof List<?>) {
            if (!ancestors.add(value)) {
                throw new IllegalArgumentException("Cyclic JSON tree");
            }

            List<Object> copy = new ArrayList<>();
            ((List<?>) value).forEach(child -> copy.add(freeze(child, ancestors, depth + 1)));
            ancestors.remove(value);

            return Collections.unmodifiableList(copy);
        }

        throw new IllegalArgumentException("Unsupported JSON value");
    }
}
