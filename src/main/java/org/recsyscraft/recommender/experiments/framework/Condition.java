package org.recsyscraft.recommender.experiments.framework;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Compiles AND conditions before publication; missing attributes never match.
 */
public class Condition {

    private final Map<String, Object> conditions = new LinkedHashMap<>();
    private final Map<String, Predicate<String>> compiled = new LinkedHashMap<>();
    private final Map<String, Pattern> patterns = new LinkedHashMap<>();
    private boolean frozen;

    public Condition() {
    }

    public Condition(Map<String, ?> values) {
        setConditions(values);
    }

    public void setCondition(String key, String value) {
        Map<String, Object> replacement = new LinkedHashMap<>(conditions);
        replacement.put(key, value);
        setConditions(replacement);
    }

    public void setConditions(Map<String, ?> values) {
        checkMutable();
        Map<String, Object> nextValues = new LinkedHashMap<>();
        Map<String, Predicate<String>> nextCompiled = new LinkedHashMap<>();
        Map<String, Pattern> nextPatterns = new LinkedHashMap<>();
        values.forEach((key, value) -> {
            if (key == null || key.isEmpty()) {
                throw new IllegalArgumentException("Empty condition key");
            }

            if (value instanceof String) {
                Pattern pattern = "*".equals(value) ? Pattern.compile(".*", Pattern.DOTALL)
                        : Pattern.compile((String) value);
                nextValues.put(key, value);
                nextPatterns.put(key, pattern);
                nextCompiled.put(key, input -> pattern.matcher(input).matches());
            } else if (value instanceof Map) {
                Map<?, ?> rule = (Map<?, ?>) value;
                if (!rule.keySet().equals(Set.of("op", "value"))
                        || !(rule.get("op") instanceof String)
                        || !(rule.get("value") instanceof Number)) {
                    throw new IllegalArgumentException("Invalid numeric condition: " + key);
                }

                String op = (String) rule.get("op");
                if (!Set.of("<", "<=", ">", ">=", "==", "!=").contains(op)
                        || !Double.isFinite(((Number) rule.get("value")).doubleValue())) {
                    throw new IllegalArgumentException("Invalid numeric operator/value: " + key);
                }

                BigDecimal expected = new BigDecimal(rule.get("value").toString());
                nextValues.put(key, Map.of("op", op, "value", expected));
                nextCompiled.put(key, input -> compare(input, expected, op));
            } else {
                throw new IllegalArgumentException(
                        "Condition must be a regex or numeric rule: " + key);
            }
        });
        conditions.clear();
        conditions.putAll(nextValues);
        compiled.clear();
        compiled.putAll(nextCompiled);
        patterns.clear();
        patterns.putAll(nextPatterns);
    }

    private static boolean compare(String input, BigDecimal expected, String op) {
        try {
            BigDecimal actual = new BigDecimal(input);
            if (!Double.isFinite(actual.doubleValue())) {
                return false;
            }

            int comparison = actual.compareTo(expected);
            switch (op) {
                case "<":
                    return comparison < 0;
                case "<=":
                    return comparison <= 0;
                case ">":
                    return comparison > 0;
                case ">=":
                    return comparison >= 0;
                case "==":
                    return comparison == 0;
                case "!=":
                    return comparison != 0;
                default:
                    return false;
            }

        } catch (NumberFormatException error) {
            return false;
        }
    }

    public Object getCondition(String key) {
        return conditions.get(key);
    }

    public Pattern getConditionRegex(String key) {
        return patterns.get(key);
    }

    public Map<String, Object> getConditions() {
        return Collections.unmodifiableMap(conditions);
    }

    public boolean matchReq(RequestContext request) {
        for (Map.Entry<String, Predicate<String>> entry : compiled.entrySet()) {
            String value = request.get(entry.getKey(), null);
            if (value == null || !entry.getValue().test(value)) {
                return false;
            }
        }

        return true;
    }

    void freeze() {
        frozen = true;
    }

    private void checkMutable() {
        if (frozen) {
            throw new IllegalStateException("Published condition is immutable");
        }
    }

    @Override
    public String toString() {
        return conditions.toString();
    }
}
