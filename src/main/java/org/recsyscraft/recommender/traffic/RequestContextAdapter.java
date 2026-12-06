package org.recsyscraft.recommender.traffic;

import org.recsyscraft.recommender.engine.Request;
import org.recsyscraft.recommender.experiments.framework.RequestContext;

/**
 * Adapts recommendation requests to the experiment framework.
 *
 * <p>Wraps engine.Request and implements the framework's RequestContext interface, allowing the
 * framework to read parameters and UID from an engine request.
 *
 * <p>Reads UID from the "uid" request parameter, or returns an empty string when absent.
 */
public class RequestContextAdapter extends RequestContext {

    private final Request request;
    private final String uid;

    public RequestContextAdapter(Request request) {
        this.request = request;
        // Capture UID eagerly.
        this.uid = request.get("uid");
    }

    @Override
    public String get(String key, String defaultStr) {
        return request.get(key, defaultStr);
    }

    @Override
    public String getUid() {
        return uid;
    }

    /**
     * Returns the underlying Request.
     */
    public Request getRequest() {
        return request;
    }
}
