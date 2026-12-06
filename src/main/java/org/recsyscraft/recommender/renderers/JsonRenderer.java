package org.recsyscraft.recommender.renderers;

import org.recsyscraft.recommender.contracts.ApiResponse;
import org.recsyscraft.recommender.contracts.TrafficResult;
import org.recsyscraft.recommender.engine.ExecutionContext;
import org.recsyscraft.recommender.engine.ExecutionOutcome;
import org.recsyscraft.recommender.engine.FinalizedResult;
import org.recsyscraft.recommender.engine.Renderer;
import org.recsyscraft.recommender.engine.RequestMetadata;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Builds protocol DTOs; Spring MVC serializes them with its shared ObjectMapper.
 */
@Component
public class JsonRenderer extends Renderer {

    public String getName() {
        return "json_renderer";
    }

    public ApiResponse render(ExecutionContext context, FinalizedResult result) {
        ExecutionOutcome outcome = result.getOutcome();
        RequestMetadata identity = context.getMetadata();
        if (outcome.getStatus() == ExecutionOutcome.Status.FAILED) {
            return ApiResponse.error(outcome.getCode(),
                    outcome.getReason(),
                    identity.getRequestId(),
                    identity.getTraceId());
        }

        TrafficResult traffic = context.getTrafficResult();
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("request_id", identity.getRequestId());
        meta.put("trace_id", identity.getTraceId());
        meta.put("scene", context.getScene());
        meta.put("chain", context.getChainId());
        meta.put("status", outcome.getStatus());
        meta.put("forced", traffic != null && traffic.isForced());
        meta.put("experiment_ids",
                traffic == null ? java.util.List.of() : traffic.getExperimentIds());
        Map<String, Object> versions = new LinkedHashMap<>();
        versions.put("traffic", traffic == null ? null : traffic.getConfigVersion());
        versions.put("chain", context.getChainVersion());
        if (traffic != null) {
            versions.putAll(traffic.getServingVersion());
        }

        meta.put("config_versions", java.util.Collections.unmodifiableMap(versions));
        if (outcome.getStatus() == ExecutionOutcome.Status.DEGRADED) {
            meta.put("degradation_reason", outcome.getReason());
        }

        Map<String, Object> debug = null;
        if (context.isDebugEnabled()) {
            debug = new LinkedHashMap<>();
            debug.put("parameters", context.getParameters().getParams());
            debug.put("parameter_sources", context.getParameters().getParamsSource());
            debug.put("assignments", context.getAssignments());
            debug.put("domain", traffic == null ? null : traffic.getDomainName());
            debug.put("domain_bucket", traffic == null ? null : traffic.getDomainBucket());
            debug.put("forced", traffic != null && traffic.isForced());
            debug.put("execution_overrides", context.getExecutionOverrides());
            debug.put("original_parameters", context.getOriginalParameters());
            debug.put("execution_events", context.getExecutionEvents());
            if (context.getProperty("recall_events") != null) {
                debug.put("recall_events", context.getProperty("recall_events"));
            }

            debug.put("process_ms", context.getDoubleProperty("process"));
        }

        ApiResponse response = ApiResponse.success(result.getItems(), meta, debug);
        return context.isDebugEnabled() ? response.withUserProfile(context.getRecallProfile())
                : response;
    }
}
