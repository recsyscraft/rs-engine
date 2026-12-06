package org.recsyscraft.recommender.configuration;

import org.recsyscraft.recommender.engine.ChainFactory;
import org.recsyscraft.recommender.engine.RenderFactory;
import org.recsyscraft.recommender.traffic.SceneRegistry;

import java.util.Map;

/**
 * Validates every declared execution reference, including currently unreachable experiments.
 */
public final class ConfigValidator {

    public void validate(SceneRegistry scenes, ChainFactory chains, RenderFactory renderers) {
        scenes.getScenes().values().forEach(scene -> scene.validateReferences(params -> {
            reference(params, "chain", value -> chains.getChain(value) != null);
            reference(params, "renderer", value -> renderers.getRenderer(value) != null);
        }));
    }

    private void reference(Map<String, Object> params,
            String key,
            java.util.function.Predicate<String> exists) {
        if (params.containsKey(key) && (!(params.get(key) instanceof String)
                || !exists.test((String) params.get(key)))) {
            throw new IllegalArgumentException("Invalid " + key + " reference: " + params.get(key));
        }
    }
}
