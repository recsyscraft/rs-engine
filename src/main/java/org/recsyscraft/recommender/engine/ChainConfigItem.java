package org.recsyscraft.recommender.engine;

import java.util.List;
import java.util.Map;

/**
 * Parsed v1 chain config, separate from resolved processor instances in ChainPlan.
 */
final class ChainConfigItem {

    static final class NodeConfig {

        final String name;

        final Map<String, Object> config;

        NodeConfig(String name, Map<String, Object> config) {
            this.name = name;
            this.config = NodeConfiguration.freeze(config);
        }
    }

    final String name;
    final String renderer;
    final List<NodeConfig> nodes;

    ChainConfigItem(String name, String renderer, List<NodeConfig> nodes) {
        this.name = name;
        this.renderer = renderer;
        this.nodes = List.copyOf(nodes);
    }
}
