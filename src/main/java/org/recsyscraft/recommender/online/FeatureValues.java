package org.recsyscraft.recommender.online;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class FeatureValues {

    private FeatureValues() {
    }

    static double number(Map<String, Object> values, String key) {
        Object value = values.get(key);
        if (!(value instanceof Number) || !Double.isFinite(((Number) value).doubleValue())) {
            throw new IllegalArgumentException("Invalid numeric feature: " + key);
        }

        return ((Number) value).doubleValue();
    }

    static Set<String> strings(Object value) {
        if (!(value instanceof List<?>)) {
            throw new IllegalArgumentException("Expected string array");
        }

        Set<String> result = new LinkedHashSet<>();
        for (Object item : (List<?>) value) {
            if (!(item instanceof String)) {
                throw new IllegalArgumentException("Expected string element");
            }

            result.add((String) item);
        }

        return result;
    }
}
