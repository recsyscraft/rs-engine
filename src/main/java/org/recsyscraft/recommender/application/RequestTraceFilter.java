package org.recsyscraft.recommender.application;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.recsyscraft.recommender.contracts.ApiCode;
import org.recsyscraft.recommender.contracts.ApiResponse;
import org.recsyscraft.recommender.engine.NanoClock;
import org.recsyscraft.recommender.engine.RequestMetadata;
import org.recsyscraft.recommender.util.TimeUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collections;
import java.util.List;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

/**
 * Establish identity before MVC validation so every error remains traceable.
 */
@Component
public class RequestTraceFilter extends OncePerRequestFilter {

    public static final String REQUEST_METADATA = RequestTraceFilter.class.getName() + ".metadata";
    private static final Logger logger = LoggerFactory.getLogger(RequestTraceFilter.class);
    public static final String X_TRACE_ID = "X-Trace-Id";
    private final ObjectMapper mapper;
    private final NanoClock clock;
    private final int budgetMillis;

    public RequestTraceFilter(ObjectMapper mapper,
            NanoClock clock,
            @Value("${rsengine.request-budget-ms:1000}") int budgetMillis) {
        if (budgetMillis <= 0) {
            throw new IllegalArgumentException("Invalid global request budget");
        }

        this.mapper = mapper;
        this.clock = clock;
        this.budgetMillis = budgetMillis;
    }

    protected void doFilterInternal(HttpServletRequest request,
            HttpServletResponse response,
            FilterChain chain) throws IOException, ServletException {
        List<String> headers = Collections.list(request.getHeaders(X_TRACE_ID));
        boolean valid = headers.isEmpty() || headers.size() == 1 && headers.get(0)
                .matches("[A-Za-z0-9_-]{1,64}");
        String traceId = valid && !headers.isEmpty() ? headers.get(0) : null;
        RequestMetadata metadata = RequestMetadata.create(clock, budgetMillis, traceId);
        request.setAttribute(REQUEST_METADATA, metadata);
        response.setHeader(X_TRACE_ID, metadata.getTraceId());
        String previousTrace = MDC.get("trace_id"), previousRequest = MDC.get("request_id");
        MDC.put("trace_id", metadata.getTraceId());
        MDC.put("request_id", metadata.getRequestId());
        long start = clock.nanoTime();

        try {
            if (!valid) {
                response.setStatus(400);
                response.setContentType("application/json");
                response.setCharacterEncoding("UTF-8");
                mapper.writeValue(response.getOutputStream(),
                        ApiResponse.error(ApiCode.INVALID_REQUEST,
                                "invalid trace header",
                                metadata.getRequestId(),
                                metadata.getTraceId()));
                return;
            }

            chain.doFilter(request, response);
        } finally {
            logger.info("HTTP_REQUEST request_id={} trace_id={} http_status={} total_ms={}",
                    metadata.getRequestId(),
                    metadata.getTraceId(),
                    response.getStatus(),
                    TimeUtils.nanosToMillis(clock.nanoTime() - start));
            if (previousTrace == null) {
                MDC.remove("trace_id");
            } else {
                MDC.put("trace_id", previousTrace);
            }

            if (previousRequest == null) {
                MDC.remove("request_id");
            } else {
                MDC.put("request_id", previousRequest);
            }
        }
    }
}
