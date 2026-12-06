package org.recsyscraft.recommender.engine;

import org.recsyscraft.recommender.contracts.ApiCode;

/**
 * Explicit degradation is distinct from a successful short circuit or an implicit partial result.
 */
public final class ExecutionOutcome {

    public enum Status {
        SUCCESS, DEGRADED, FAILED
    }

    private final Status status;
    private final ApiCode code;
    private final String reason;

    private ExecutionOutcome(Status status, ApiCode code, String reason) {
        this.status = status;
        this.code = code;
        this.reason = reason;
    }

    public static ExecutionOutcome success() {
        return new ExecutionOutcome(Status.SUCCESS, ApiCode.OK, "success");
    }

    public static ExecutionOutcome degraded(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Missing degradation reason");
        }

        return new ExecutionOutcome(Status.DEGRADED, ApiCode.OK, reason);
    }

    public static ExecutionOutcome failed(ApiCode code, String reason) {
        if (code == ApiCode.OK) {
            throw new IllegalArgumentException("Invalid failure code");
        }

        return new ExecutionOutcome(Status.FAILED, code, reason);
    }

    public Status getStatus() {
        return status;
    }

    public ApiCode getCode() {
        return code;
    }

    public String getReason() {
        return reason;
    }
}
