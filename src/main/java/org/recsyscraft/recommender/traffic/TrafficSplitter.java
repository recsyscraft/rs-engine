package org.recsyscraft.recommender.traffic;

import org.recsyscraft.recommender.contracts.ParameterSnapshot;
import org.recsyscraft.recommender.contracts.TrafficResult;
import org.recsyscraft.recommender.engine.Request;
import org.recsyscraft.recommender.experiments.framework.MultiLayerExpFramework;
import org.recsyscraft.recommender.experiments.framework.SplitResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Multi-layer traffic splitter that manages configuration and writes matched parameters back to the
 * request.
 */
@Component
public class TrafficSplitter {

    private static final Logger logger = LoggerFactory.getLogger(TrafficSplitter.class);
    private final MultiLayerExpFramework framework;
    private final SceneRegistry scenes;

    @Autowired
    public TrafficSplitter(MultiLayerExpFramework framework, SceneRegistry scenes) {
        this.framework = framework;
        this.scenes = scenes;
    }

    public void initScenes(String directory) {
        scenes.load(directory);
    }

    /**
     * Scene allocation precedes all domain and layer allocation.
     */
    public TrafficResult split(Request request, String scene) {
        return split(request, scene, scenes);
    }

    public TrafficResult split(Request request, String scene, SceneRegistry registry) {
        ScenePolicy policy = registry.select(scene);
        if (policy == null) {
            return TrafficResult.failure(scene,
                    registry.isInitialized() ? "UNKNOWN_SCENE" : "NOT_INITIALIZED");
        }

        request.set("scene", policy.getName());
        String limit = request.get("limit", null);
        if (limit != null) {
            try {
                int count = Integer.parseInt(limit);
                if (count < 1 || count > policy.getMaxLimit()) {
                    throw new IllegalArgumentException("Invalid limit");
                }

            } catch (IllegalArgumentException e) {
                return TrafficResult.failure(policy.getName(), "INVALID_LIMIT");
            }
        }

        SplitResult result = policy.split(new RequestContextAdapter(request));
        writeBack(request, result);

        return new TrafficResult(policy.getName(),
                result.getStatus().name(),
                result.getConfigVersion(),
                new ParameterSnapshot(result.getParameters().getParams(),
                        result.getParameters().getParamsSource()),
                result.getAssignments(),
                result.getDomainName(),
                result.getDomainBucket(),
                result.isForced());
    }

    private void writeBack(Request request, SplitResult result) {
        if (result.isSuccessful()) {
            result.getParameters().getParams()
                    .forEach((key, value) -> request.set(key, String.valueOf(value)));
        }
    }

    public TrafficSplitter(MultiLayerExpFramework framework) {
        this(framework, null);
    }

    public int init(String configPath) {
        int ret = framework.loadConfig(configPath);
        if (ret == 0) {
            logger.info("Initialized multi-layer traffic splitting from {}", configPath);
        } else {
            logger.error("Failed to initialize traffic splitting from {}", configPath);
        }

        return ret;
    }

    /**
     * Atomically publish a successful load; retain the previous configuration on failure.
     */
    public int reload(String configPath) {
        return framework.reloadConfig(configPath);
    }

    /**
     * Single-framework adapter for direct callers; HTTP uses scene-aware split.
     */
    public SplitResult split(Request request) {
        SplitResult result = framework.split(new RequestContextAdapter(request));
        writeBack(request, result);

        return result;
    }

    public boolean getInitStatus() {
        return scenes != null ? scenes.isInitialized() : framework.isInitialized();
    }
}
