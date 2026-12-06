package org.recsyscraft.recommender.engine;

import org.recsyscraft.recommender.contracts.TrafficResult;

import java.util.Map;
import java.util.Objects;

/**
 * Captures routing and execution choices once, before processors mutate the legacy request.
 */
public final class EngineInput {

    private final RequestMetadata metadata;
    private final int limit;
    private final boolean debug;
    private final Request request;
    private final TrafficResult traffic;
    private final String chainId;
    private final ChainPlan chain;
    private final Renderer renderer;
    private final Map<String, String> originalParameters;
    private final Map<String, String> executionOverrides;

    public EngineInput(Request request,
            TrafficResult traffic,
            String chainId,
            ChainPlan chain,
            Renderer renderer,
            Map<String, String> originalParameters,
            Map<String, String> executionOverrides) {
        this(request,
                traffic,
                chainId,
                chain,
                renderer,
                originalParameters,
                executionOverrides,
                RequestMetadata.defaults(),
                20,
                false);
    }

    public EngineInput(Request request,
            TrafficResult traffic,
            String chainId,
            ChainPlan chain,
            Renderer renderer,
            Map<String, String> originalParameters,
            Map<String, String> executionOverrides,
            RequestMetadata metadata,
            int limit,
            boolean debug) {
        if (limit < 1) {
            throw new IllegalArgumentException("Invalid limit");
        }

        this.metadata = Objects.requireNonNull(metadata);
        this.limit = limit;
        this.debug = debug;
        this.request = Objects.requireNonNull(request);
        this.traffic = Objects.requireNonNull(traffic);
        if (!traffic.isSuccessful()) {
            throw new IllegalArgumentException("Failed traffic result cannot enter the engine");
        }

        this.chainId = Objects.requireNonNull(chainId);
        this.chain = Objects.requireNonNull(chain);
        if (!chainId.equals(chain.getName())) {
            throw new IllegalArgumentException("Chain ID does not match selected plan");
        }

        this.renderer = Objects.requireNonNull(renderer);
        this.originalParameters = Map.copyOf(originalParameters);
        this.executionOverrides = Map.copyOf(executionOverrides);
    }

    public RequestMetadata getMetadata() {
        return metadata;
    }

    public int getLimit() {
        return limit;
    }

    public boolean isDebugEnabled() {
        return debug;
    }

    public Request getRequest() {
        return request;
    }

    public TrafficResult getTraffic() {
        return traffic;
    }

    public String getChainId() {
        return chainId;
    }

    public ChainPlan getChain() {
        return chain;
    }

    public Renderer getRenderer() {
        return renderer;
    }

    public Map<String, String> getOriginalParameters() {
        return originalParameters;
    }

    public Map<String, String> getExecutionOverrides() {
        return executionOverrides;
    }
}
