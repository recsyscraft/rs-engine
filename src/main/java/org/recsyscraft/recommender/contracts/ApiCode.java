package org.recsyscraft.recommender.contracts;

public enum ApiCode {
    OK(200),
    INVALID_REQUEST(400),
    UNKNOWN_SCENE(400),
    UNKNOWN_EXPERIMENT(400),
    INVALID_FORCED_EXPERIMENTS(400),
    UNKNOWN_OVERRIDE(400),
    DEBUG_DISABLED(403),
    METHOD_NOT_ALLOWED(405),
    NOT_ACCEPTABLE(406),
    UNSUPPORTED_MEDIA_TYPE(415),
    NOT_READY(503),
    CONFIGURATION_ERROR(500),
    EXECUTION_FAILED(500),
    RENDER_FAILED(500),
    DEADLINE_EXCEEDED(504);

    private final int httpStatus;

    ApiCode(int httpStatus) {
        this.httpStatus = httpStatus;
    }

    public int getHttpStatus() {
        return httpStatus;
    }
}
