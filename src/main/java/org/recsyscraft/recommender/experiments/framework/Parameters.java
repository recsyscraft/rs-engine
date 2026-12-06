package org.recsyscraft.recommender.experiments.framework;

import org.recsyscraft.recommender.contracts.ParamSource;
import org.recsyscraft.recommender.contracts.ParameterValues;
import org.recsyscraft.recommender.contracts.ParameterView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.Map;

/**
 * Merged experiment parameters.
 *
 * <p>Stores parameter values and the source of each effective value. Later experiment layers
 * overwrite earlier values with the same key.
 */
public class Parameters implements ParameterView {

    private static final Logger logger = LoggerFactory.getLogger(Parameters.class);
    private final java.util.Map<String, Object> params = new java.util.HashMap<>();
    private final java.util.Map<String, ParamSource> paramsSource = new java.util.HashMap<>();
    private boolean frozen;

    public Parameters() {
    }

    /**
     * Clears all parameters.
     */
    public void reset() {
        checkMutable();
        params.clear();
        paramsSource.clear();
    }

    /**
     * Checks whether the specified key exists.
     */
    public boolean hasKey(String key) {
        return params.containsKey(key);
    }

    /**
     * Returns the raw value, or null when absent.
     */
    public Object getValue(String key) {
        return params.get(key);
    }

    /**
     * Returns the parameter source, or null when no source is recorded.
     */
    public ParamSource getSource(String key) {
        return paramsSource.get(key);
    }

    /**
     * Sets a parameter value.
     */
    public void setValue(String key, Object value) {
        checkMutable();
        ParameterValues.validate(key, value);
        params.put(key, value);
        // set source to null
        paramsSource.remove(key);
    }

    /**
     * Updates the effective value and source together, replacing both previous entries.
     */
    public void setValue(String key, Object value, ParamSource source) {
        checkMutable();
        ParameterValues.validate(key, value);
        params.put(key, value);
        if (source == null) {
            paramsSource.remove(key);
        } else {
            paramsSource.put(key, source);
        }
    }

    /**
     * Sets a parameter source.
     */
    public void setSource(String key, ParamSource value) {
        checkMutable();
        if (!params.containsKey(key)) {
            throw new IllegalArgumentException("Parameter does not exist: " + key);
        }

        if (value == null) {
            paramsSource.remove(key);
        } else {
            paramsSource.put(key, value);
        }
    }

    /**
     * Returns a read-only view of all parameters.
     */
    public Map<String, Object> getParams() {
        return Collections.unmodifiableMap(params);
    }

    /**
     * Returns a read-only view of all parameter sources.
     */
    public Map<String, ParamSource> getParamsSource() {
        return Collections.unmodifiableMap(paramsSource);
    }

    void freeze() {
        frozen = true;
    }

    Parameters immutableCopy() {
        Parameters copy = new Parameters();
        copy.params.putAll(params);
        copy.paramsSource.putAll(paramsSource);
        copy.freeze();

        return copy;
    }

    private void checkMutable() {
        if (frozen) {
            throw new IllegalStateException("Published parameters are immutable");
        }
    }

    /**
     * Logs all parameters.
     */
    public void dump() {
        logger.debug("Parameters dump:");
        for (Map.Entry<String, Object> kv : params.entrySet()) {
            ParamSource source = paramsSource.get(kv.getKey());
            logger.debug("  {} = {} (source: {})", kv.getKey(), kv.getValue(), source);
        }
    }
}
