package org.recsyscraft.recommender.contracts;

import java.util.Map;

/**
 * Immutable scalar values and their final sources at the traffic/engine boundary.
 */
public final class ParameterSnapshot implements ParameterView {

    private final Map<String, Object> params;
    private final Map<String, ParamSource> sources;

    public ParameterSnapshot(Map<String, Object> params, Map<String, ParamSource> sources) {
        params.forEach(ParameterValues::validate);
        if (!params.keySet().containsAll(sources.keySet())) {
            throw new IllegalArgumentException("Source without parameter");
        }

        this.params = Map.copyOf(params);
        this.sources = Map.copyOf(sources);
    }

    public static ParameterSnapshot empty() {
        return new ParameterSnapshot(Map.of(), Map.of());
    }

    public Map<String, Object> getParams() {
        return params;
    }

    public Map<String, ParamSource> getParamsSource() {
        return sources;
    }
}
