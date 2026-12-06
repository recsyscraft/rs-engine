package org.recsyscraft.recommender.engine;

import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Read-only registry built once from all Spring-managed Renderer beans.
 */
@Component
public class RenderFactory {

    private final Map<String, Renderer> components;

    public RenderFactory(List<Renderer> beans) {
        Map<String, Renderer> registry = new LinkedHashMap<>();
        for (Renderer bean : beans) {
            String name = ComponentNames.requireValid(bean.getName());
            if (registry.putIfAbsent(name, bean) != null) {
                throw new IllegalArgumentException("Duplicate Renderer registration: " + name);
            }
        }

        components = Map.copyOf(registry);
    }

    public Renderer getRenderer(String name) {
        return components.get(name);
    }

    public Map<String, Renderer> getRegistered() {
        return components;
    }
}
