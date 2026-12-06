package org.recsyscraft.recommender.application;

import org.recsyscraft.recommender.contracts.ApiCode;
import org.recsyscraft.recommender.contracts.ApiResponse;
import org.recsyscraft.recommender.engine.RequestMetadata;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import javax.servlet.http.HttpServletRequest;

@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ApiResponse> invalid(ApiException exception, HttpServletRequest request) {
        return error(exception.getCode(), exception.getMessage(), request);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiResponse> unsupported(HttpServletRequest request) {
        return error(ApiCode.UNSUPPORTED_MEDIA_TYPE, "POST requires form encoding", request);
    }

    @ExceptionHandler(org.springframework.web.HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse> methodNotAllowed(HttpServletRequest request) {
        return error(ApiCode.METHOD_NOT_ALLOWED, "unsupported HTTP method", request);
    }

    @ExceptionHandler(org.springframework.web.HttpMediaTypeNotAcceptableException.class)
    public ResponseEntity<ApiResponse> notAcceptable(HttpServletRequest request) {
        return error(ApiCode.NOT_ACCEPTABLE, "response requires JSON", request);
    }

    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotWritableException.class)
    public ResponseEntity<ApiResponse> serializationFailed(HttpServletRequest request) {
        return error(ApiCode.RENDER_FAILED, "response serialization failed", request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse> unexpected(Exception exception, HttpServletRequest request) {
        org.slf4j.LoggerFactory.getLogger(ApiExceptionHandler.class)
                .error("Unhandled HTTP failure", exception);

        return error(ApiCode.EXECUTION_FAILED, "request processing failed", request);
    }

    private ResponseEntity<ApiResponse> error(ApiCode code,
            String message,
            HttpServletRequest request) {
        RequestMetadata metadata = (RequestMetadata) request.getAttribute(RequestTraceFilter.REQUEST_METADATA);
        if (metadata == null) {
            metadata = RequestMetadata.defaults();
        }

        return RsEngineController.response(ApiResponse.error(code,
                message,
                metadata.getRequestId(),
                metadata.getTraceId()));
    }
}
