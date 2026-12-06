package org.recsyscraft.recommender.engine;

import java.util.UUID;

/**
 * Server-owned identity and deadline; kept outside mutable request business parameters.
 */
public final class RequestMetadata {

    private final String requestId;
    private final String traceId;
    private final Deadline deadline;

    public RequestMetadata(String requestId, String traceId, Deadline deadline) {
        this.requestId = java.util.Objects.requireNonNull(requestId);
        this.traceId = java.util.Objects.requireNonNull(traceId);
        this.deadline = java.util.Objects.requireNonNull(deadline);
    }

    public static RequestMetadata create(NanoClock clock, long budgetMillis, String traceId) {
        return new RequestMetadata(UUID.randomUUID().toString(),
                traceId == null ? UUID.randomUUID().toString() : traceId,
                Deadline.afterMillis(clock, budgetMillis));
    }

    public static RequestMetadata defaults() {
        return create(System::nanoTime, 1000, null);
    }

    public String getRequestId() {
        return requestId;
    }

    public String getTraceId() {
        return traceId;
    }

    public Deadline getDeadline() {
        return deadline;
    }
}
