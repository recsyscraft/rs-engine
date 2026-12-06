package org.recsyscraft.recommender.engine;

import java.util.HashMap;
import java.util.Map;

/**
 * Request container.
 *
 * <p>Stores regular, POST, and configuration parameters, with support for layer-specific lookups.
 */
public class Request {

    /**
     * Regular request parameters: URL query and merged values
     */
    private final Map<String, String> params = new HashMap<>();

    /**
     * POST parameters
     */
    private final Map<String, String> postParams = new HashMap<>();

    /**
     * Parameters supplied by configuration or experiments
     */
    private final Map<String, String> configParams = new HashMap<>();

    // Per-request metadata, including typed experiment results; never serialized as request
    // parameters.
    private final Map<String, Object> attributes = new HashMap<>();

    public void setAttribute(String key, Object value) {
        attributes.put(key, value);
    }

    public Object getAttribute(String key) {
        return attributes.get(key);
    }

    private String queryString = "";
    private String path = "";
    private String remoteIp = "";

    public Request() {
    }

    // ---- Basic parameter lookup ----

    /**
     * Returns a parameter, defaulting to an empty string.
     */
    public String get(String param) {
        return get(param, "");
    }

    /**
     * Returns a parameter with a fallback value. Lookup order: params, postParams, then
     * configParams.
     */
    public String get(String param, String defaultValue) {
        String v = params.get(param);
        if (v != null) {
            return v;
        }

        v = postParams.get(param);
        if (v != null) {
            return v;
        }

        v = configParams.get(param);

        return v != null ? v : defaultValue;
    }

    /**
     * Returns an integer parameter.
     */
    public int getInt(String param, int defaultValue) {
        String v = get(param, null);
        if (v == null || v.isEmpty()) {
            return defaultValue;
        }

        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    /**
     * Returns a double parameter.
     */
    public double getDouble(String param, double defaultValue) {
        String v = get(param, null);
        if (v == null || v.isEmpty()) {
            return defaultValue;
        }

        try {
            return Double.parseDouble(v);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    /**
     * Returns true when the parameter equals "true", ignoring case.
     */
    public boolean getBoolean(String param, boolean defaultValue) {
        String v = get(param, null);
        if (v == null || v.isEmpty()) {
            return defaultValue;
        }

        return "true".equalsIgnoreCase(v);
    }

    // ---- Layer-specific parameter lookup ----

    /**
     * Looks up a layer-specific parameter.
     *
     * <p>Lookup order: layerName.param, then param in params/configParams. Supports layered
     * experiment configuration; phase3.diversity overrides global diversity.
     */
    public String getByLayer(String layerName, String param) {
        return getByLayer(layerName, param, "");
    }

    public String getByLayer(String layerName, String param, String defaultValue) {
        String layeredKey = layerName + "." + param;
        String v = get(layeredKey, null);
        if (v != null) {
            return v;
        }

        return get(param, defaultValue);
    }

    public int getByLayer(String layerName, String param, int defaultValue) {
        String layeredKey = layerName + "." + param;
        String v = get(layeredKey, null);
        if (v != null && !v.isEmpty()) {
            try {
                return Integer.parseInt(v);
            } catch (NumberFormatException ignored) {
            }
        }

        return getInt(param, defaultValue);
    }

    public double getByLayer(String layerName, String param, double defaultValue) {
        String layeredKey = layerName + "." + param;
        String v = get(layeredKey, null);
        if (v != null && !v.isEmpty()) {
            try {
                return Double.parseDouble(v);
            } catch (NumberFormatException ignored) {
            }
        }

        return getDouble(param, defaultValue);
    }

    // ---- Parameter setters ----

    /**
     * Sets a request parameter.
     */
    public void set(String key, String value) {
        params.put(key, value);
    }

    /**
     * Sets a configuration parameter.
     */
    public void setConfigParam(String key, String value) {
        configParams.put(key, value);
    }

    /**
     * Sets a layer-specific configuration parameter.
     */
    public void setConfigParam(String layerName, String key, String value) {
        configParams.put(layerName + "." + key, value);
    }

    // ---- Parameter maps ----
    public Map<String, String> getPostParams() {
        return postParams;
    }

    public Map<String, String> getConfigParams() {
        return configParams;
    }

    public Map<String, String> getParams() {
        return params;
    }

    /**
     * Returns all parameters merged from params, postParams, and configParams.
     */
    public Map<String, String> gets() {
        return getAllParams();
    }

    public Map<String, String> getAllParams() {
        Map<String, String> all = new HashMap<>();
        all.putAll(configParams);
        all.putAll(postParams);
        // Regular params have the highest precedence.
        all.putAll(params);

        return all;
    }

    // ---- Request metadata ----
    public String getQueryString() {
        return queryString;
    }

    public void setQueryString(String queryString) {
        this.queryString = queryString;
    }

    public String getPath() {
        return path;
    }

    public void setPath(String path) {
        this.path = path;
    }

    public String getRemoteIp() {
        return remoteIp;
    }

    public void setRemoteIp(String remoteIp) {
        this.remoteIp = remoteIp;
    }
}
