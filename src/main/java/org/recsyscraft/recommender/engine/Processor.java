package org.recsyscraft.recommender.engine;

import java.util.Map;

/**
 * Singleton extension: request state and node config belong to ExecutionContext.
 */
public abstract class Processor {

    public abstract String getName();

    public abstract int process(ExecutionContext context, Result result);

    /**
     * Override to validate supported business node config without storing it on the bean.
     */
    public void validateConfig(Map<String, Object> config) {
        if (!config.isEmpty()) {
            throw new IllegalArgumentException(
                    "Unsupported node config for " + getName() + ": " + config.keySet());
        }
    }

    public int callNextProcessor(ExecutionContext context, Result result) {
        return context.getExecution().executeNext(context, result);
    }
}
