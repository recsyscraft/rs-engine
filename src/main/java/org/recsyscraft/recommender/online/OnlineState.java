package org.recsyscraft.recommender.online;

import org.recsyscraft.recommender.engine.ExecutionContext;

import java.util.List;
import java.util.Map;

/**
 * Mutable only on the request thread; profile and rows are immutable snapshots.
 */
public final class OnlineState {

    public final String uid, featureVersion;
    public final Map<String, Object> profile;
    public boolean popularityFallback;
    public Map<String, List<Float>> rows = Map.of();

    public OnlineState(String uid, String version, Map<String, Object> profile) {
        this.uid = uid;
        this.featureVersion = version;
        this.profile = profile == null ? null : FeatureClient.freeze(profile);
    }

    public static OnlineState get(ExecutionContext context) {
        OnlineState state = (OnlineState) context.getProperty(OnlineState.class.getName());
        if (state == null) {
            throw new IllegalStateException("User profile processor must run first");
        }

        return state;
    }
}
