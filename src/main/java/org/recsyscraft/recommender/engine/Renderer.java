package org.recsyscraft.recommender.engine;

import org.recsyscraft.recommender.contracts.ApiResponse;

/**
 * Protocol mapping only: item identity and order have already been finalized.
 */
public abstract class Renderer {

    public abstract String getName();

    public abstract ApiResponse render(ExecutionContext context, FinalizedResult result);
}
