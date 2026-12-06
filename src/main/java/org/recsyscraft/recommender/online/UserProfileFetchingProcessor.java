package org.recsyscraft.recommender.online;

import org.recsyscraft.recommender.engine.ExecutionContext;
import org.recsyscraft.recommender.engine.Processor;
import org.recsyscraft.recommender.engine.Result;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

@Component
@Profile("online")
public class UserProfileFetchingProcessor extends Processor {

    private final FeatureClient client;
    private final CandidateExclusions exclusions;
    private final String version;

    public UserProfileFetchingProcessor(FeatureClient client,
            CandidateExclusions exclusions,
            @Value("${rsengine.online.feature-version:v1}") String version) {
        this.client = client;
        this.exclusions = exclusions;
        this.version = version;
        if (version.isBlank()) {
            throw new IllegalArgumentException("Explicit feature version required");
        }
    }

    public String getName() {
        return "user_profile_fetching";
    }

    public int process(ExecutionContext context, Result result) {
        String uid = context.getOriginalParameters().getOrDefault("uid", "");
        Map<String, Object> profile = null;
        if (!uid.isEmpty()) {
            try {
                profile = client.fetch(uid,
                        List.of(),
                        version,
                        context.getMetadata().getTraceId(),
                        context.getDeadline()).get(uid);
            } catch (io.grpc.StatusRuntimeException ex) {
                ServingFallback.requireAllowed(context, ex);
                result.markDegraded("profile_rpc_popularity_fallback");
            }
        }

        context.setProperty(OnlineState.class.getName(), new OnlineState(uid, version, profile));
        context.setRecallProfile(profile == null ? Map.of() : profile);
        context.setRecallExclusions(exclusions.excludedItems(uid));
        if (profile == null && result.getDegradationReason() == null) {
            result.markDegraded("anonymous_or_missing_profile_popularity");
        }

        return callNextProcessor(context, result);
    }
}
