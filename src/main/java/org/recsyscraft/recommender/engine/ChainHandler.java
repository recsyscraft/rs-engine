package org.recsyscraft.recommender.engine;

import org.recsyscraft.recommender.contracts.ApiCode;
import org.recsyscraft.recommender.contracts.ApiResponse;
import org.recsyscraft.recommender.util.TimeUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Execute, capture outcome, finalize, render and log through one exit path.
 */
@Component
public class ChainHandler {

    private static final Logger logger = LoggerFactory.getLogger(ChainHandler.class);
    private final ResponseFinalizer finalizer;
    private final DeliveryLogger delivery;

    public ChainHandler(ResponseFinalizer finalizer, DeliveryLogger delivery) {
        this.finalizer = finalizer;
        this.delivery = delivery;
    }

    public ApiResponse handle(EngineInput input) {
        Execution execution = new Execution(input.getChain());
        ExecutionContext context = new ExecutionContext(input, execution);
        Result result = new Result();
        long start = input.getMetadata().getDeadline().nanoTime();
        ExecutionOutcome outcome;
        try {
            int code = execution.execute(context, result);
            outcome = code != 0 ? ExecutionOutcome.failed(ApiCode.EXECUTION_FAILED,
                    "processor execution failed")
                    : result.getDegradationReason() == null ? ExecutionOutcome.success()
                            : ExecutionOutcome.degraded(result.getDegradationReason());
        } catch (BudgetExceededException e) {
            outcome = result.getDegradationReason() == null
                    ? ExecutionOutcome.failed(ApiCode.DEADLINE_EXCEEDED,
                    "execution budget exhausted")
                    : ExecutionOutcome.degraded(result.getDegradationReason());
        } catch (RuntimeException e) {
            logger.error("Execution failed trace_id={}", input.getMetadata().getTraceId(), e);
            outcome = ExecutionOutcome.failed(ApiCode.EXECUTION_FAILED,
                    "processor execution failed");
        } finally {
            context.setDoubleProperty("process",
                    TimeUtils.nanosToMillis(input.getMetadata().getDeadline().nanoTime() - start));
        }

        FinalizedResult finalized = finalizer.finalizeResult(context, outcome, result);

        ApiResponse response;
        try {
            if (finalized.getOutcome().getStatus() == ExecutionOutcome.Status.SUCCESS) {
                input.getMetadata().getDeadline().check();
            }

            response = input.getRenderer().render(context, finalized);
            if (finalized.getOutcome().getStatus() == ExecutionOutcome.Status.SUCCESS) {
                input.getMetadata().getDeadline().check();
            }

            if (!matchesFinalizedResponse(response, context, finalized)) {
                throw new IllegalStateException("Renderer changed finalized response");
            }
        } catch (BudgetExceededException e) {
            finalized = new FinalizedResult(ExecutionOutcome.failed(ApiCode.DEADLINE_EXCEEDED,
                    "request budget exhausted"), java.util.List.of());
            response = ApiResponse.error(ApiCode.DEADLINE_EXCEEDED,
                    "request budget exhausted",
                    input.getMetadata().getRequestId(),
                    input.getMetadata().getTraceId());
        } catch (RuntimeException e) {
            logger.error("Render failed trace_id={}", input.getMetadata().getTraceId(), e);
            finalized = new FinalizedResult(ExecutionOutcome.failed(ApiCode.RENDER_FAILED,
                    "response rendering failed"), java.util.List.of());
            response = ApiResponse.error(ApiCode.RENDER_FAILED,
                    "response rendering failed",
                    input.getMetadata().getRequestId(),
                    input.getMetadata().getTraceId());
        }

        try {
            delivery.record(context, finalized);
        } catch (RuntimeException e) {
            logger.error("Delivery log failed trace_id={}", input.getMetadata().getTraceId(), e);
        }

        logger.info("EXECUTION trace_id={} status={} process_ms={}",
                input.getMetadata().getTraceId(),
                finalized.getOutcome().getStatus(),
                context.getDoubleProperty("process"));

        return response;
    }

    private boolean matchesFinalizedResponse(ApiResponse response,
            ExecutionContext context,
            FinalizedResult finalized) {
        if (response == null || response.getCode() != finalized.getOutcome().getCode()) {
            return false;
        }

        RequestMetadata metadata = context.getMetadata();
        if (response.getCode() != ApiCode.OK) {
            return response.getData() == null && response.getMeta() == null
                    && response.getDebug() == null && metadata.getRequestId()
                    .equals(response.getRequestId()) && metadata.getTraceId()
                    .equals(response.getTraceId());
        }

        if (response.getData() == null || !response.getData().getItems()
                .equals(finalized.getItems()) || response.getMeta() == null) {
            return false;
        }

        java.util.Map<String, Object> meta = response.getMeta();
        Object versionsValue = meta.get("config_versions");
        if (!(versionsValue instanceof java.util.Map<?, ?>)) {
            return false;
        }

        java.util.Map<?, ?> versions = (java.util.Map<?, ?>) versionsValue;
        if (!context.getTrafficResult().getServingVersion().entrySet().stream()
                .allMatch(entry -> entry.getValue().equals(versions.get(entry.getKey())))) {
            return false;
        }

        return java.util.Objects.equals(context.getTrafficResult().getConfigVersion(),
                versions.get("traffic")) && context.getChainVersion().equals(versions.get("chain"))
                && metadata.getRequestId().equals(meta.get("request_id")) && metadata.getTraceId()
                .equals(meta.get("trace_id")) && context.getScene().equals(meta.get("scene"))
                && context.getChainId().equals(meta.get("chain")) && finalized.getOutcome()
                .getStatus().name().equals(String.valueOf(meta.get("status")))
                && context.getTrafficResult().getExperimentIds().equals(meta.get("experiment_ids"))
                && Boolean.valueOf(context.getTrafficResult().isForced()).equals(meta.get("forced"))
                && (context.isDebugEnabled() || response.getDebug() == null);
    }
}
