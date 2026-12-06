package org.recsyscraft.recommender.configuration;

import org.recsyscraft.recommender.engine.ChainFactory;
import org.recsyscraft.recommender.engine.ChainPlan;
import org.recsyscraft.recommender.traffic.SceneRegistry;

import java.time.Instant;
import java.util.Map;

/**
 * Owns detached registries that are never reloaded after publication.
 */
public final class ServingSnapshot {

    private final SceneRegistry scenes;
    private final ChainFactory chains;
    private final Map<String, String> version;

    ServingSnapshot(SceneRegistry scenes, ChainFactory chains, String contentVersion) {
        this.scenes = scenes;
        this.chains = chains;
        version = Map.of("content_version",
                contentVersion,
                "release_version",
                java.util.UUID.randomUUID().toString(),
                "published_at",
                Instant.now().toString());
    }

    public org.recsyscraft.recommender.contracts.TrafficResult split(org.recsyscraft.recommender.traffic.TrafficSplitter splitter,
            org.recsyscraft.recommender.engine.Request request,
            String scene) {
        org.recsyscraft.recommender.contracts.TrafficResult result = splitter.split(request,
                scene,
                scenes);

        return result.withServingVersion(version);
    }

    public ChainPlan chain(String name) {
        return chains.getChain(name);
    }

    public Map<String, String> version() {
        return version;
    }
}
