package org.recsyscraft.recommender.experiments.framework;

import org.recsyscraft.recommender.contracts.ParameterValues;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Concrete experiment definition.
 *
 * <p>Extends ExperimentBase and stores raw configured parameters. A matched A/B variant
 * contributes
 * its parameters to the request's merged Parameters.
 */
public class Experiment extends ExperimentBase {

    private final Map<String, Object> parameters = new HashMap<>();

    public Experiment() {
    }

    /**
     * Sets an experiment parameter.
     */
    public void setParameter(String key, Object value) {
        checkMutable();
        ParameterValues.validate(key, value);
        parameters.put(key, value);
    }

    /**
     * Returns a read-only view of configured parameters, without source metadata.
     */
    public Map<String, Object> getParameters() {
        return Collections.unmodifiableMap(parameters);
    }
}
