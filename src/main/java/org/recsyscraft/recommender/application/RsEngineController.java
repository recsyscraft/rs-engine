package org.recsyscraft.recommender.application;

import org.recsyscraft.recommender.contracts.ApiCode;
import org.recsyscraft.recommender.contracts.ApiResponse;
import org.recsyscraft.recommender.engine.Request;
import org.recsyscraft.recommender.engine.RequestMetadata;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.info.BuildProperties;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import javax.servlet.http.HttpServletRequest;

/**
 * HTTP adaptation only; body DTOs use Spring's shared ObjectMapper.
 */
@RestController
public class RsEngineController {

    private final RecommendationService service;
    private final org.springframework.boot.info.BuildProperties build;

    @Autowired
    public RsEngineController(RecommendationService service,
            ObjectProvider<BuildProperties> build) {
        this.service = service;
        this.build = build.getIfAvailable();
    }

    public RsEngineController(RecommendationService service) {
        this.service = service;
        this.build = null;
    }

    @GetMapping(value = "/recommend", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse> recommendGet(HttpServletRequest request) {
        return recommend(request);
    }

    @PostMapping(value = "/recommend", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse> recommendPost(HttpServletRequest request) {
        return recommend(request);
    }

    private ResponseEntity<ApiResponse> recommend(HttpServletRequest http) {
        Request request = new Request();
        request.setPath(http.getRequestURI());
        request.setRemoteIp(http.getRemoteAddr());
        http.getParameterMap().forEach((key, values) -> {
            if (values == null || values.length != 1) {
                throw new ApiException(ApiCode.INVALID_REQUEST, "duplicate request field");
            }

            request.set(key, values[0]);
        });

        RequestMetadata metadata = (RequestMetadata) http.getAttribute(RequestTraceFilter.REQUEST_METADATA);

        return response(service.recommend(request,
                metadata == null ? RequestMetadata.defaults() : metadata));
    }

    static ResponseEntity<ApiResponse> response(ApiResponse body) {
        return ResponseEntity.status(body.getCode().getHttpStatus())
                .contentType(new MediaType(MediaType.APPLICATION_JSON, StandardCharsets.UTF_8))
                .body(body);
    }

    @GetMapping(value = "/version", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> version() {
        return Map.of("service",
                "rs-engine",
                "version",
                build == null ? "development" : build.getVersion());
    }

    @GetMapping(value = "/health", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> health() {
        boolean ready = service.isReady();

        return ResponseEntity.status(ready ? 200 : 503)
                .body(Map.of("status", ready ? "READY" : "NOT_READY"));
    }
}
