package org.recsyscraft.recommender.contracts;

import java.math.BigDecimal;
import java.util.Map;

/**
 * Read-only effective parameters. Wrong types fail rather than silently changing behavior.
 */
public interface ParameterView {

    Map<String, Object> getParams();

    Map<String, ParamSource> getParamsSource();

    default Object getValue(String key) {
        return getParams().get(key);
    }

    default ParamSource getSource(String key) {
        return getParamsSource().get(key);
    }

    default String getString(String key, String fallback) {
        Object value = getValue(key);
        if (value == null) {
            return fallback;
        }

        if (value instanceof String) {
            return (String) value;
        }

        throw new IllegalArgumentException("Expected string parameter: " + key);
    }

    default int getInt(String key, int fallback) {
        Object value = getValue(key);
        if (value == null) {
            return fallback;
        }

        if (value instanceof Number) {
            return new BigDecimal(value.toString()).intValueExact();
        }

        throw new IllegalArgumentException("Expected integer parameter: " + key);
    }

    default double getDouble(String key, double fallback) {
        Object value = getValue(key);
        if (value == null) {
            return fallback;
        }

        if (value instanceof Number) {
            return ((Number) value).doubleValue();
        }

        throw new IllegalArgumentException("Expected number parameter: " + key);
    }

    default boolean getBoolean(String key, boolean fallback) {
        Object value = getValue(key);
        if (value == null) {
            return fallback;
        }

        if (value instanceof Boolean) {
            return (Boolean) value;
        }

        throw new IllegalArgumentException("Expected boolean parameter: " + key);
    }
}
