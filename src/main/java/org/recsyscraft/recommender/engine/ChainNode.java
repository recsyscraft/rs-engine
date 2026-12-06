package org.recsyscraft.recommender.engine;

import java.util.Map;
import java.util.Objects;

/**
 * Immutable node configuration plus a Spring-managed stateless processor reference.
 */
public final class ChainNode {

    private final String name;
    private final Processor processor;
    private final Map<String, Object> config;

    public ChainNode(Processor processor, Map<String, Object> config) {
        this.processor = Objects.requireNonNull(processor);
        this.name = ComponentNames.requireValid(processor.getName());
        this.config = NodeConfiguration.freeze(Objects.requireNonNull(config));

        // Framework owns timeout_ms; processor owns every other configuration key.
        Map<String, Object> businessConfig = new java.util.LinkedHashMap<>(this.config);
        businessConfig.remove("timeout_ms");
        processor.validateConfig(java.util.Collections.unmodifiableMap(businessConfig));
    }

    public String getName() {
        return name;
    }

    public Processor getProcessor() {
        return processor;
    }

    public Map<String, Object> getConfig() {
        return config;
    }
}
