package org.recsyscraft.recommender.application;

import org.recsyscraft.recommender.configuration.ServingSnapshot;
import org.recsyscraft.recommender.contracts.ApiCode;
import org.recsyscraft.recommender.contracts.ApiResponse;
import org.recsyscraft.recommender.contracts.TrafficResult;
import org.recsyscraft.recommender.engine.BudgetExceededException;
import org.recsyscraft.recommender.engine.ChainFactory;
import org.recsyscraft.recommender.engine.ChainHandler;
import org.recsyscraft.recommender.engine.ChainPlan;
import org.recsyscraft.recommender.engine.EngineInput;
import org.recsyscraft.recommender.engine.RenderFactory;
import org.recsyscraft.recommender.engine.Renderer;
import org.recsyscraft.recommender.engine.Request;
import org.recsyscraft.recommender.engine.RequestMetadata;
import org.recsyscraft.recommender.traffic.TrafficSplitter;
import org.recsyscraft.recommender.util.TimeUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;

/**
 * Validates input, selects traffic and the fixed execution plan, then calls the engine.
 */
@Service
public class RecommendationService {

    private static final Logger logger = LoggerFactory.getLogger(RecommendationService.class);

    @Autowired(required = false)
    private org.recsyscraft.recommender.configuration.ConfigLoader configurations;

    private final TrafficSplitter splitter;
    private final ChainFactory chains;
    private final RenderFactory renderers;
    private final ChainHandler handler;
    private final boolean debugEnabled;
    private final InputPolicy inputs;

    @Autowired
    public RecommendationService(TrafficSplitter splitter,
            ChainFactory chains,
            RenderFactory renderers,
            ChainHandler handler,
            @Value("${rsengine.debug-enabled:false}") boolean debugEnabled,
            InputPolicy inputs) {
        this.splitter = splitter;
        this.chains = chains;
        this.renderers = renderers;
        this.handler = handler;
        this.debugEnabled = debugEnabled;
        this.inputs = inputs;
    }

    public RecommendationService(TrafficSplitter splitter,
            ChainFactory chains,
            RenderFactory renderers,
            ChainHandler handler,
            boolean debugEnabled) {
        this(splitter, chains, renderers, handler, debugEnabled, new InputPolicy(""));
    }

    public boolean isReady() {
        return configurations != null ? configurations.isReady()
                : splitter.getInitStatus() && chains.isInitialized();
    }

    public ApiResponse recommend(Request request) {
        return recommend(request, RequestMetadata.defaults());
    }

    public ApiResponse recommend(Request request, RequestMetadata metadata) {
        ServingSnapshot snapshot = configurations == null ? null : configurations.current();
        request.setAttribute("trace_id", metadata.getTraceId());
        try {
            Map<String, String> original = Map.copyOf(request.getAllParams());
            if (!original.keySet().stream().allMatch(inputs::accepts)) {
                return error(metadata, ApiCode.INVALID_REQUEST, "unknown request field");
            }

            String debug = original.get("debug");
            if (debug != null && !debug.equals("true") && !debug.equals("false")) {
                return error(metadata, ApiCode.INVALID_REQUEST, "invalid debug flag");
            }

            if ("true".equals(debug) && !debugEnabled) {
                return error(metadata, ApiCode.DEBUG_DISABLED, "debug mode is disabled");
            }

            boolean diagnostic = debugEnabled && "true".equals(debug);
            Map<String, String> overrides = new HashMap<>();
            for (String key : new String[]{"chain", "renderer", "exp"}) {
                if (original.containsKey(key)) {
                    if (!diagnostic) {
                        return error(metadata,
                                ApiCode.DEBUG_DISABLED,
                                "manual overrides require debug mode");
                    }

                    if (original.get(key).isBlank()) {
                        return error(metadata, ApiCode.INVALID_REQUEST, "empty execution override");
                    }

                    overrides.put(key, original.get(key));
                }
            }

            String limitText = original.getOrDefault("limit", "20");
            int limit;
            try {
                if (!limitText.matches("[0-9]+")) {
                    throw new IllegalArgumentException();
                }

                limit = Integer.parseInt(limitText);
                if (limit <= 0) {
                    throw new IllegalArgumentException();
                }

            } catch (IllegalArgumentException e) {
                return error(metadata, ApiCode.INVALID_REQUEST, "invalid limit");
            }

            request.set("limit", limitText);
            metadata.getDeadline().check();
            long splitStart = metadata.getDeadline().nanoTime();
            TrafficResult traffic =
                    snapshot == null ? splitter.split(request, original.get("scene"))
                            : snapshot.split(splitter, request, original.get("scene"));
            logger.info("TRAFFIC_SPLIT trace_id={} scene={} status={} elapsed_ms={}",
                    metadata.getTraceId(),
                    traffic.getScene(),
                    traffic.getStatus(),
                    TimeUtils.nanosToMillis(metadata.getDeadline().nanoTime() - splitStart));
            if (!traffic.isSuccessful()) {
                ApiCode code;
                switch (traffic.getStatus()) {
                    case UNKNOWN_SCENE:
                        code = ApiCode.UNKNOWN_SCENE;
                        break;
                    case UNKNOWN_EXPERIMENT:
                        code = ApiCode.UNKNOWN_EXPERIMENT;
                        break;
                    case INVALID_FORCED_EXPERIMENTS:
                        code = ApiCode.INVALID_FORCED_EXPERIMENTS;
                        break;
                    case INVALID_LIMIT:
                        code = ApiCode.INVALID_REQUEST;
                        break;
                    case NOT_INITIALIZED:
                        code = ApiCode.NOT_READY;
                        break;
                    default:
                        code = ApiCode.CONFIGURATION_ERROR;
                }

                return error(metadata, code, "traffic allocation failed");
            }

            String chainId = overrides.containsKey("chain") ? overrides.get("chain")
                    : traffic.getParameters().getString("chain", "");
            ChainPlan chain = snapshot == null ? chains.getChain(chainId) : snapshot.chain(chainId);
            if (chain == null) {
                return error(metadata,
                        overrides.containsKey("chain") ? ApiCode.UNKNOWN_OVERRIDE
                                : ApiCode.CONFIGURATION_ERROR,
                        "unknown execution chain");
            }

            String rendererId = overrides.containsKey("renderer") ? overrides.get("renderer")
                    : traffic.getParameters().getString("renderer", "");
            boolean configuredRenderer =
                    overrides.containsKey("renderer") || traffic.getParameters().getParams()
                            .containsKey("renderer");

            Renderer renderer =
                    configuredRenderer ? renderers.getRenderer(rendererId) : chain.getRenderer();
            if (renderer == null) {
                return error(metadata,
                        overrides.containsKey("renderer") ? ApiCode.UNKNOWN_OVERRIDE
                                : ApiCode.CONFIGURATION_ERROR,
                        "unknown renderer");
            }

            request.set("chain", chainId);
            if (!rendererId.isEmpty()) {
                request.set("renderer", rendererId);
            }

            return handler.handle(new EngineInput(request,
                    traffic,
                    chainId,
                    chain,
                    renderer,
                    original,
                    overrides,
                    metadata,
                    limit,
                    diagnostic));
        } catch (BudgetExceededException e) {
            return error(metadata, ApiCode.DEADLINE_EXCEEDED, "request budget exhausted");
        } catch (RuntimeException e) {
            logger.error("Application failure trace_id={}", metadata.getTraceId(), e);

            return error(metadata, ApiCode.CONFIGURATION_ERROR, "invalid serving configuration");
        }
    }

    private ApiResponse error(RequestMetadata metadata, ApiCode code, String message) {
        logger.info("REQUEST_FAILURE trace_id={} code={}", metadata.getTraceId(), code);

        return ApiResponse.error(code, message, metadata.getRequestId(), metadata.getTraceId());
    }
}
