package org.recsyscraft.recommender.engine;

public final class BudgetExceededException extends RuntimeException {

    public BudgetExceededException() {
        super("Execution budget exhausted");
    }
}
