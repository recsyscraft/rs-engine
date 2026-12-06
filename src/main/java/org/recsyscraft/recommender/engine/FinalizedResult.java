package org.recsyscraft.recommender.engine;

import org.recsyscraft.recommender.contracts.RecommendedItem;

import java.util.List;

/**
 * Renderer receives an immutable delivery snapshot, never mutable processor candidates.
 */
public final class FinalizedResult {

    private final ExecutionOutcome outcome;
    private final List<RecommendedItem> items;

    public FinalizedResult(ExecutionOutcome outcome, List<RecommendedItem> items) {
        this.outcome = outcome;
        this.items = outcome.getStatus() == ExecutionOutcome.Status.FAILED ? List.of()
                : List.copyOf(items);
    }

    public ExecutionOutcome getOutcome() {
        return outcome;
    }

    public List<RecommendedItem> getItems() {
        return items;
    }
}
