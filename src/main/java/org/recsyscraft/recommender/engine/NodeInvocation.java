package org.recsyscraft.recommender.engine;

import java.util.Map;

/**
 * Request-local invocation frame; execution restores the parent frame on unwind.
 */
public final class NodeInvocation {

    boolean nextCalled;

    private final ChainPlan plan;
    private final int index;

    NodeInvocation(ChainPlan plan, int index) {
        this.plan = plan;
        this.index = index;
    }

    public String getNodeId() {
        return plan.getName() + ":" + index;
    }

    public int getIndex() {
        return index;
    }

    public String getName() {
        return plan.getNodes().get(index).getName();
    }

    public Map<String, Object> getConfig() {
        return plan.getNodes().get(index).getConfig();
    }

    ChainPlan getPlan() {
        return plan;
    }
}
