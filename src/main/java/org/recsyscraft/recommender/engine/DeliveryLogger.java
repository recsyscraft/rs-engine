package org.recsyscraft.recommender.engine;

/**
 * Logs the finalized response prepared for delivery, not exposure or click feedback.
 */
public interface DeliveryLogger {

    void record(ExecutionContext context, FinalizedResult result);
}
