package org.recsyscraft.recommender.engine;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Strict parsing and whole-directory publication of immutable v1 execution plans.
 */
@Component
public class ChainFactory {

    private static final Logger logger = LoggerFactory.getLogger(ChainFactory.class);
    private volatile Map<String, ChainPlan> plans = Map.of();
    private volatile String lastLoadError = "";
    private final ProcessorFactory processors;
    private final RenderFactory renderers;

    private final ObjectMapper mapper = new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    public ChainFactory(ProcessorFactory processors, RenderFactory renderers) {
        this.processors = processors;
        this.renderers = renderers;
    }

    public synchronized int loadConfig(String directory) {
        try {
            String path = directory.replace('\\', '/');
            if (!path.startsWith("classpath:") && !path.startsWith("file:")) {
                path = "file:" + path;
            }

            Resource[] files = new PathMatchingResourcePatternResolver().getResources(
                    path.replaceAll("/+$", "") + "/*.json");
            if (files.length == 0) {
                throw new IllegalArgumentException("No chain configuration files");
            }

            String version = UUID.randomUUID().toString();
            Map<String, ChainPlan> replacement = new HashMap<>();
            for (Resource file : files) {
                ChainConfigItem config;
                try (InputStream input = file.getInputStream()) {
                    config = parse(mapper.readTree(input));
                }

                if (!(config.name + ".json").equals(file.getFilename())) {
                    throw new IllegalArgumentException("Chain name differs from filename");
                }

                Renderer renderer = renderers.getRenderer(config.renderer);
                if (renderer == null) {
                    throw new IllegalArgumentException("Unknown renderer: " + config.renderer);
                }

                List<ChainNode> nodes = new ArrayList<>();
                for (ChainConfigItem.NodeConfig node : config.nodes) {
                    Processor processor = processors.getProcessor(node.name);
                    if (processor == null) {
                        throw new IllegalArgumentException("Unknown processor: " + node.name);
                    }

                    nodes.add(new ChainNode(processor, node.config));
                }

                ChainPlan plan = new ChainPlan(config.name, version, nodes, renderer);
                if (replacement.putIfAbsent(plan.getName(), plan) != null) {
                    throw new IllegalArgumentException("Duplicate chain: " + plan.getName());
                }
            }

            plans = Map.copyOf(replacement);
            lastLoadError = "";

            return 0;
        } catch (Exception e) {
            lastLoadError = e.getMessage();
            logger.error("Failed to load chains from {}: {}", directory, lastLoadError);

            return -1;
        }
    }

    private ChainConfigItem parse(JsonNode root) {
        fields(root, Set.of("schema_version", "name", "renderer", "processors"));
        JsonNode version = root.get("schema_version");
        if (version == null || !version.isIntegralNumber() || !version.canConvertToInt()
                || version.intValue() != 1) {
            throw new IllegalArgumentException("Expected chain schema_version=1");
        }

        String name = name(root.get("name"));
        String renderer = name(root.get("renderer"));
        JsonNode processors = root.get("processors");
        if (processors == null || !processors.isArray() || processors.isEmpty()) {
            throw new IllegalArgumentException("Expected nonempty processors array");
        }

        List<ChainConfigItem.NodeConfig> nodes = new ArrayList<>();
        for (JsonNode node : processors) {
            fields(node, Set.of("name", "config"));
            String processor = name(node.get("name"));
            JsonNode config = node.get("config");
            if (config == null || !config.isObject()) {
                throw new IllegalArgumentException("Expected node config object");
            }

            nodes.add(new ChainConfigItem.NodeConfig(processor,
                    mapper.convertValue(config, new TypeReference<Map<String, Object>>() {
                    })));
        }

        return new ChainConfigItem(name, renderer, nodes);
    }

    private static String name(JsonNode node) {
        if (node == null || !node.isTextual()) {
            throw new IllegalArgumentException("Expected component name");
        }

        return ComponentNames.requireValid(node.textValue());
    }

    private static void fields(JsonNode node, Set<String> allowed) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("Expected configuration object");
        }

        node.fieldNames().forEachRemaining(key -> {
            if (!allowed.contains(key)) {
                throw new IllegalArgumentException("Unsupported chain field: " + key);
            }
        });
    }

    public boolean isInitialized() {
        return !plans.isEmpty();
    }

    public ChainPlan getChain(String name) {
        return plans.get(name);
    }

    public String getLastLoadError() {
        return lastLoadError;
    }
}
