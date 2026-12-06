package org.recsyscraft.recommender.processors;

import org.recsyscraft.recommender.engine.ExecutionContext;
import org.recsyscraft.recommender.engine.Processor;
import org.recsyscraft.recommender.engine.Result;
import org.springframework.stereotype.Component;

/**
 * Default processor.
 *
 * <p>No-op implementation returning 0, used as a placeholder in chain configurations and tests.
 */
@Component
public class DefaultProcessor extends Processor {

    public DefaultProcessor() {
    }

    @Override
    public String getName() {
        return "default_processor";
    }

    @Override
    public int process(ExecutionContext context, Result result) {
        return 0;
    }
}
