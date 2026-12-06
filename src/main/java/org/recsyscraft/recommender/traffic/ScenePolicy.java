package org.recsyscraft.recommender.traffic;

import org.recsyscraft.recommender.experiments.framework.MultiLayerExpFramework;

/**
 * Server-side scene policy, selected before domain and layer allocation.
 */
public final class ScenePolicy {

    private final String name;
    private final int maxLimit;
    private final MultiLayerExpFramework framework;

    ScenePolicy(String name, int maxLimit, MultiLayerExpFramework framework) {
        this.name = name;
        this.maxLimit = maxLimit;
        this.framework = framework;
    }

    public void validateReferences(java.util.function.Consumer<java.util.Map<String, Object>> validator) {
        framework.validateReferences(validator);
    }

    public String getName() {
        return name;
    }

    public int getMaxLimit() {
        return maxLimit;
    }

    org.recsyscraft.recommender.experiments.framework.SplitResult split(RequestContextAdapter request) {
        return framework.split(request);
    }
}
