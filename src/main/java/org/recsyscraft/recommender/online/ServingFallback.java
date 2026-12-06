package org.recsyscraft.recommender.online;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import org.recsyscraft.recommender.engine.ExecutionContext;

/**
 * Only transient serving failures may use an explicitly enabled popularity fallback.
 */
final class ServingFallback {

    private ServingFallback() {
    }

    static void requireAllowed(ExecutionContext context, StatusRuntimeException failure) {
        context.getDeadline().check();
        Status.Code code = failure.getStatus().getCode();
        if (!context.getParameters().getBoolean("serving_fallback_enabled", false)
                || !(code == Status.Code.UNAVAILABLE
                || code == Status.Code.RESOURCE_EXHAUSTED
                || code == Status.Code.DEADLINE_EXCEEDED)) {
            throw failure;
        }
    }
}
