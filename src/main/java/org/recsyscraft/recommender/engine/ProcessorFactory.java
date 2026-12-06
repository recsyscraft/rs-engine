package org.recsyscraft.recommender.engine;

import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Read-only registry built once from all Spring-managed Processor beans.
 */
@Component
public class ProcessorFactory {

    private final Map<String, Processor> components;

    public ProcessorFactory(List<Processor> beans) {
        Map<String, Processor> registry = new LinkedHashMap<>();
        for (Processor bean : beans) {
            String name = ComponentNames.requireValid(bean.getName());
            if (registry.putIfAbsent(name, bean) != null) {
                throw new IllegalArgumentException("Duplicate Processor registration: " + name);
            }
        }

        components = Map.copyOf(registry);
    }

    public Processor getProcessor(String name) {
        return components.get(name);
    }

    public Map<String, Processor> getRegistered() {
        return components;
    }
}
