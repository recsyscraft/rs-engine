package org.recsyscraft.recommender.traffic;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.recsyscraft.recommender.experiments.framework.MultiLayerExpFramework;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Builds every scene before atomically publishing the complete scene registry.
 */
@Component
public class SceneRegistry {

    private static final class Snapshot {

        final String defaultScene;

        final Map<String, ScenePolicy> scenes;

        Snapshot(String defaultScene, Map<String, ScenePolicy> scenes) {
            this.defaultScene = defaultScene;
            this.scenes = Map.copyOf(scenes);
        }
    }

    private volatile Snapshot snapshot;

    public synchronized void load(String directory) {
        String base = directory.replace('\\', '/');
        if (!base.startsWith("classpath:") && !base.startsWith("file:")) {
            base = "file:" + base;
        }

        if (!base.endsWith("/")) {
            base += "/";
        }

        ObjectMapper mapper = new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        try (InputStream input = new DefaultResourceLoader().getResource(base + "scenes.json")
                .getInputStream()) {
            JsonNode root = mapper.readTree(input);
            fields(root, Set.of("schema_version", "default_scene", "scenes"));
            if (!root.path("schema_version").isIntegralNumber() || !root.path("schema_version")
                    .canConvertToInt() || root.path("schema_version").intValue() != 1) {
                throw new IllegalArgumentException("Unsupported scene schema version");
            }

            String defaultScene = identifier(root.get("default_scene"));
            JsonNode entries = root.get("scenes");
            if (entries == null || !entries.isArray() || entries.isEmpty()) {
                throw new IllegalArgumentException("Missing scenes");
            }

            Map<String, ScenePolicy> scenes = new HashMap<>();
            for (JsonNode entry : entries) {
                fields(entry, Set.of("name", "experiment_path", "max_limit"));
                String name = identifier(entry.get("name"));
                JsonNode pathNode = entry.get("experiment_path");
                String path = pathNode != null && pathNode.isTextual() ? pathNode.textValue() : "";
                // Relative directory references cannot escape the configuration root.
                if (!path.matches("[A-Za-z0-9_.-]+(/[A-Za-z0-9_.-]+)*") || java.util.Arrays.stream(
                        path.split("/")).anyMatch(p -> p.equals(".") || p.equals(".."))) {
                    throw new IllegalArgumentException("Invalid experiment_path: " + path);
                }

                JsonNode limit = entry.get("max_limit");
                if (limit == null || !limit.isIntegralNumber() || !limit.canConvertToInt()
                        || limit.intValue() <= 0) {
                    throw new IllegalArgumentException("Invalid max_limit: " + name);
                }

                MultiLayerExpFramework framework = new MultiLayerExpFramework();
                if (framework.loadConfig(base + path) != 0) {
                    throw new IllegalArgumentException(
                            "Scene " + name + ": " + framework.getLastLoadError());
                }

                if (scenes.putIfAbsent(name, new ScenePolicy(name, limit.intValue(), framework))
                        != null) {
                    throw new IllegalArgumentException("Duplicate scene: " + name);
                }
            }

            if (!scenes.containsKey(defaultScene)) {
                throw new IllegalArgumentException("Unknown default scene");
            }

            snapshot = new Snapshot(defaultScene, scenes);
        } catch (Exception e) {
            throw new IllegalArgumentException("Failed to load scenes from " + directory, e);
        }
    }

    public ScenePolicy select(String requested) {
        Snapshot current = snapshot;
        if (current == null) {
            return null;
        }

        return current.scenes.get(requested == null ? current.defaultScene : requested);
    }

    public Map<String, ScenePolicy> getScenes() {
        return snapshot == null ? Map.of() : snapshot.scenes;
    }

    public boolean isInitialized() {
        return snapshot != null;
    }

    private static String identifier(JsonNode value) {
        if (value == null || !value.isTextual() || value.textValue().length() > 128
                || value.textValue().contains("..") || !value.textValue()
                .matches("[A-Za-z0-9_][A-Za-z0-9_.-]*")) {
            throw new IllegalArgumentException("Invalid scene identifier");
        }

        return value.textValue();
    }

    private static void fields(JsonNode node, Set<String> allowed) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("Expected configuration object");
        }

        node.fieldNames().forEachRemaining(key -> {
            if (!allowed.contains(key)) {
                throw new IllegalArgumentException("Unknown scene field: " + key);
            }
        });
    }
}
