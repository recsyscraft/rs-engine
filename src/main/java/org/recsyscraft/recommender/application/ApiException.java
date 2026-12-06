package org.recsyscraft.recommender.application;

import org.recsyscraft.recommender.contracts.ApiCode;

public final class ApiException extends RuntimeException {

    private final ApiCode code;

    public ApiException(ApiCode code, String message) {
        super(message);
        this.code = code;
    }

    public ApiCode getCode() {
        return code;
    }
}
