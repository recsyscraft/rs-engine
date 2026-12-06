package org.recsyscraft.recommender.contracts;

import org.recsyscraft.recommender.util.TimeUtils;

/**
 * Inclusive time contains downstream calls; self time excludes their inclusive elapsed time.
 */
public final class ExecutionEvent {

    private final String nodeId;
    private final String name;
    private final String status;
    private final double inclusiveMs;
    private final double selfMs;

    public ExecutionEvent(String nodeId, String name, String status, long inclusive, long self) {
        this.nodeId = nodeId;
        this.name = name;
        this.status = status;
        this.inclusiveMs = TimeUtils.nanosToMillis(inclusive);
        this.selfMs = TimeUtils.nanosToMillis(self);
    }

    public String getNodeId() {
        return nodeId;
    }

    public String getName() {
        return name;
    }

    public String getStatus() {
        return status;
    }

    public double getInclusiveMs() {
        return inclusiveMs;
    }

    public double getSelfMs() {
        return selfMs;
    }
}
