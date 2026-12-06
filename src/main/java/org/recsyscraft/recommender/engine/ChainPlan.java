package org.recsyscraft.recommender.engine;

import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Published execution plan. Node identity is plan name + ordered index.
 */
public final class ChainPlan {

    private final String name;
    private final String version;
    private final List<ChainNode> nodes;
    private final Renderer renderer;

    public ChainPlan(String name, String version, List<ChainNode> nodes, Renderer renderer) {
        this.name = ComponentNames.requireValid(name);
        this.version = Objects.requireNonNull(version);
        this.nodes = List.copyOf(nodes);
        this.renderer = Objects.requireNonNull(renderer);
        if (this.nodes.isEmpty()) {
            throw new IllegalArgumentException("Chain must contain at least one node");
        }

        Set<String> names = new HashSet<>();
        Set<Processor> instances = Collections.newSetFromMap(new IdentityHashMap<>());
        for (ChainNode node : this.nodes) {
            if (!names.add(node.getName()) || !instances.add(node.getProcessor())) {
                throw new IllegalArgumentException(
                        "Repeated processor in chain: " + node.getName());
            }
        }
    }

    public String getName() {
        return name;
    }

    public String getVersion() {
        return version;
    }

    public List<ChainNode> getNodes() {
        return nodes;
    }

    public Renderer getRenderer() {
        return renderer;
    }
}
