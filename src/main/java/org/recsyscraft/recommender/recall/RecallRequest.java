package org.recsyscraft.recommender.recall;

import org.recsyscraft.recommender.contracts.ParameterSnapshot;
import org.recsyscraft.recommender.contracts.ParameterView;
import org.recsyscraft.recommender.engine.Deadline;

import java.util.Map;
import java.util.Set;

/**
 * Worker input: no mutable ExecutionContext, Request, Result or node state crosses threads.
 */
public final class RecallRequest {

    private final Map<String, String> input;
    private final ParameterSnapshot parameters;
    private final Set<String> excludedIds;
    private final Deadline deadline;
    private final String traceId, requestId;
    private final int size;
    private final Map<String, Object> profile;

    public RecallRequest(Map<String, String> input,
            ParameterView parameters,
            Set<String> excludedIds,
            Deadline deadline,
            String traceId,
            String requestId,
            int size) {
        this(input, parameters, excludedIds, deadline, traceId, requestId, size, Map.of());
    }

    public RecallRequest(Map<String, String> input,
            ParameterView parameters,
            Set<String> excludedIds,
            Deadline deadline,
            String traceId,
            String requestId,
            int size,
            Map<String, Object> profile) {
        this.profile = org.recsyscraft.recommender.contracts.JsonValues.freezeMap(profile);
        this.input = Map.copyOf(input);
        this.parameters = new ParameterSnapshot(parameters.getParams(),
                parameters.getParamsSource());
        this.excludedIds = Set.copyOf(excludedIds);
        this.deadline = deadline;
        this.traceId = traceId;
        this.requestId = requestId;
        this.size = size;
    }

    public Map<String, Object> getProfile() {
        return profile;
    }

    public Map<String, String> getInput() {
        return input;
    }

    public String getUid() {
        return input.getOrDefault("uid", "");
    }

    public ParameterView getParameters() {
        return parameters;
    }

    public Set<String> getExcludedIds() {
        return excludedIds;
    }

    public Deadline getDeadline() {
        return deadline;
    }

    public long remainingBudgetMillis() {
        return deadline.remainingMillis();
    }

    public String getTraceId() {
        return traceId;
    }

    public String getRequestId() {
        return requestId;
    }

    public int getSize() {
        return size;
    }
}
