package org.recsyscraft.recommender.contracts;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Map;

/**
 * Single public recommendation protocol for both success and errors.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public final class ApiResponse {

    public static final class Data {

        private final List<RecommendedItem> items;

        private Data(List<RecommendedItem> items) {
            this.items = List.copyOf(items);
        }

        public List<RecommendedItem> getItems() {
            return items;
        }

        public int getTotal() {
            return items.size();
        }
    }

    private final ApiCode code;
    private final String message;
    private final Data data;
    private final Map<String, Object> meta;
    private final Map<String, Object> debug;
    private final String requestId;
    private final String traceId;

    private ApiResponse(ApiCode code,
            String message,
            Data data,
            Map<String, Object> meta,
            Map<String, Object> debug,
            String requestId,
            String traceId) {
        this.userProfile = null;
        this.code = code;
        this.message = message;
        this.data = data;
        this.meta = meta == null ? null : freezeProtocolMap(meta);
        this.debug = debug == null ? null : freezeProtocolMap(debug);
        this.requestId = requestId;
        this.traceId = traceId;
    }

    private static Map<String, Object> freezeProtocolMap(Map<String, Object> values) {
        @SuppressWarnings("unchecked") Map<String, Object> frozen = (Map<String, Object>) freezeProtocol(
                values,
                java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()),
                0);

        return frozen;
    }

    private static Object freezeProtocol(Object value, java.util.Set<Object> ancestors, int depth) {
        if (depth > 64) {
            throw new IllegalArgumentException("Protocol tree is too deep");
        }

        if (value instanceof Map<?, ?>) {
            if (!ancestors.add(value)) {
                throw new IllegalArgumentException("Cyclic protocol tree");
            }

            Map<String, Object> copy = new java.util.LinkedHashMap<>();
            ((Map<?, ?>) value).forEach((key, child) -> {
                if (!(key instanceof String)) {
                    throw new IllegalArgumentException("Invalid protocol key");
                }

                copy.put((String) key, freezeProtocol(child, ancestors, depth + 1));
            });
            ancestors.remove(value);

            return java.util.Collections.unmodifiableMap(copy);
        }

        if (value instanceof java.util.List<?>) {
            if (!ancestors.add(value)) {
                throw new IllegalArgumentException("Cyclic protocol tree");
            }

            java.util.List<Object> copy = new java.util.ArrayList<>();
            ((java.util.List<?>) value).forEach(child -> copy.add(freezeProtocol(child,
                    ancestors,
                    depth + 1)));
            ancestors.remove(value);

            return java.util.Collections.unmodifiableList(copy);
        }

        // These contract objects are final immutable values with supported Jackson getters.
        if (value instanceof ParamSource || value instanceof ExperimentAssignment
                || value instanceof ExecutionEvent || value instanceof RecommendedItem
                || value instanceof Enum<?>) {
            return value;
        }

        return JsonValues.copyValue(value);
    }

    public static ApiResponse success(List<RecommendedItem> items,
            Map<String, Object> meta,
            Map<String, Object> debug) {
        return new ApiResponse(ApiCode.OK, "success", new Data(items), meta, debug, null, null);
    }

    public static ApiResponse error(ApiCode code,
            String message,
            String requestId,
            String traceId) {
        if (code == ApiCode.OK) {
            throw new IllegalArgumentException("Error code cannot be OK");
        }

        return new ApiResponse(code, message, null, null, null, requestId, traceId);
    }

    private final Map<String, Object> userProfile;

    public ApiResponse withUserProfile(Map<String, Object> profile) {
        return new ApiResponse(this, profile);
    }

    private ApiResponse(ApiResponse source, Map<String, Object> profile) {
        this.code = source.code;
        this.message = source.message;
        this.data = source.data;
        this.meta = source.meta;
        this.debug = source.debug;
        this.requestId = source.requestId;
        this.traceId = source.traceId;
        this.userProfile = JsonValues.freezeMap(profile == null ? Map.of() : profile);
    }

    @JsonProperty("user_profile")
    public Map<String, Object> getUserProfile() {
        return userProfile;
    }

    public ApiCode getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }

    public Data getData() {
        return data;
    }

    public Map<String, Object> getMeta() {
        return meta;
    }

    public Map<String, Object> getDebug() {
        return debug;
    }

    @JsonProperty("request_id")
    public String getRequestId() {
        return requestId;
    }

    @JsonProperty("trace_id")
    public String getTraceId() {
        return traceId;
    }
}
