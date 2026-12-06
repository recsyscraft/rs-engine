package org.recsyscraft.recommender.experiments.framework;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.recsyscraft.recommender.contracts.ParameterValues;
import org.recsyscraft.recommender.experiments.framework.ExperimentConfigMeta.DomainConfigMeta;
import org.recsyscraft.recommender.experiments.framework.ExperimentConfigMeta.ExpConfigMeta;
import org.recsyscraft.recommender.experiments.framework.ExperimentConfigMeta.LayerConfigMeta;
import org.recsyscraft.recommender.experiments.framework.ExperimentConfigMeta.RootEntryConfigMeta;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.core.io.Resource;

import java.io.InputStream;
import java.util.Map;
import java.util.Set;

/**
 * Strict v1 parser. Semantic range/role validation belongs to ExperimentConfig.
 */
public class ConfigLoadHelper {

    private static final Logger logger = LoggerFactory.getLogger(ConfigLoadHelper.class);

    private final ObjectMapper mapper = new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    String configPath = "";

    private String lastError = "";

    public String getLastError() {
        return lastError;
    }

    private Resource resource(String filename) {
        String path =
                configPath.startsWith("classpath:") || configPath.startsWith("file:") ? configPath
                        : "file:" + configPath.replace('\\', '/');

        return new DefaultResourceLoader().getResource(path.replaceAll("/+$", "") + "/" + filename);
    }

    private JsonNode read(String filename) throws Exception {
        try (InputStream input = resource(filename).getInputStream()) {
            JsonNode node = mapper.readTree(input);
            require(node != null && node.isObject(), filename + " must be an object");

            return node;
        }
    }

    public int loadDefaultParams(Map<String, Object> defaults) {
        try {
            parameterMap(read("default.parameters.json"), defaults);

            return 0;
        } catch (Exception error) {
            return failed(error);
        }
    }

    public int loadRootEntry(RootEntryConfigMeta meta) {
        try {
            JsonNode root = read("root.entry.json");
            fields(root,
                    Set.of("schema_version",
                            "domain_hash_base",
                            "domain_hash_seed",
                            "launch_layers",
                            "domains"));
            version(root);
            meta.hashBase = integer(root, "domain_hash_base");
            meta.hashSeed = seed(root, "domain_hash_seed");
            for (JsonNode ref : array(root, "launch_layers")) {
                meta.launcherLayers.add(layerReference(ref, true));
            }

            for (JsonNode node : array(root, "domains")) {
                fields(node, Set.of("name", "bucket_start", "bucket_end", "layers"));
                DomainConfigMeta domain = new DomainConfigMeta();
                domain.name = name(node);
                domain.bucketStart = integer(node, "bucket_start");
                domain.bucketEnd = integer(node, "bucket_end");
                for (JsonNode ref : array(node, "layers")) {
                    domain.layers.add(layerReference(ref, false));
                }

                meta.domains.add(domain);
            }

            return 0;
        } catch (Exception error) {
            return failed(error);
        }
    }

    public int loadLayer(String name, LayerConfigMeta meta) {
        try {
            parseLayer(read(identifier(name) + ".json"), meta);
            require(name.equals(meta.name), "Layer name mismatch: " + name);

            return 0;
        } catch (Exception error) {
            return failed(error);
        }
    }

    private LayerConfigMeta layerReference(JsonNode ref, boolean launch) throws Exception {
        require(ref.isTextual(), "Layer reference must be an identifier");
        String name = identifier(ref.textValue());
        LayerConfigMeta layer = new LayerConfigMeta();
        JsonNode node = read(name + ".json");
        if (launch && node.has("params")) {
            parseLaunch(node, name, layer);
        } else {
            parseLayer(node, layer);
        }
        require(name.equals(layer.name), "Layer name mismatch: " + name);

        return layer;
    }

    private void parseLayer(JsonNode node, LayerConfigMeta meta) {
        fields(node,
                Set.of("schema_version",
                        "name",
                        "hash_base",
                        "hash_seed",
                        "conditions",
                        "experiments"));
        version(node);
        meta.name = name(node);
        meta.hashBase = integer(node, "hash_base");
        meta.hashSeed = seed(node, "hash_seed");
        parseConditions(node, meta);

        for (JsonNode nodeExp : array(node, "experiments")) {
            fields(nodeExp,
                    Set.of("name", "owner", "description", "bucket_start", "bucket_end", "params"));
            ExpConfigMeta exp = new ExpConfigMeta();
            exp.name = name(nodeExp);
            exp.bucketStart = integer(nodeExp, "bucket_start");
            exp.bucketEnd = integer(nodeExp, "bucket_end");
            exp.owner = optionalText(nodeExp, "owner");
            exp.desc = optionalText(nodeExp, "description");
            parameterMap(nodeExp.path("params"), exp.params);
            meta.experiments.add(exp);
        }
    }

    private void parseLaunch(JsonNode node, String name, LayerConfigMeta meta) {
        fields(node, Set.of("schema_version", "conditions", "params"));
        version(node);
        meta.name = name;
        meta.hashBase = 1;
        parseConditions(node, meta);

        ExpConfigMeta baseline = new ExpConfigMeta();
        baseline.name = name;
        baseline.bucketEnd = meta.hashBase;
        parameterMap(node.path("params"), baseline.params);
        meta.experiments.add(baseline);
    }

    private void parseConditions(JsonNode node, LayerConfigMeta meta) {
        JsonNode conditions = node.path("conditions");
        if (!conditions.isMissingNode()) {
            require(conditions.isObject(), "conditions must be an object");
            conditions.fields().forEachRemaining(entry -> meta.conditions.put(entry.getKey(),
                    mapper.convertValue(entry.getValue(), Object.class)));
        }
    }

    private void parameterMap(JsonNode node, Map<String, Object> target) {
        require(node.isObject(), "params must be an object");
        node.fields().forEachRemaining(entry -> {
            Object value = mapper.convertValue(entry.getValue(), Object.class);
            ParameterValues.validate(entry.getKey(), value);
            target.put(entry.getKey(), value);
        });
    }

    private static void fields(JsonNode node, Set<String> allowed) {
        require(node.isObject(), "Expected configuration object");
        node.fieldNames().forEachRemaining(field -> require(allowed.contains(field),
                "Unsupported field: " + field));
    }

    private static void version(JsonNode node) {
        if (node.has("schema_version")) {
            require(integer(node, "schema_version") == 1, "Only schema_version=1 is supported");
        }
    }

    private static JsonNode array(JsonNode node, String field) {
        JsonNode value = node.path(field);
        require(value.isArray(), field + " must be an array");

        return value;
    }

    private static int integer(JsonNode node, String field) {
        JsonNode value = node.path(field);
        require(value.isIntegralNumber() && value.canConvertToInt(),
                field + " must be a 32-bit integer");

        return value.intValue();
    }

    private static String optionalText(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (value.isMissingNode()) {
            return "";
        }

        require(value.isTextual(), field + " must be a string");

        return value.textValue();
    }

    private static String seed(JsonNode node, String field) {
        JsonNode seed = node.path(field);
        String value = seed.isIntegralNumber() ? seed.asText() : optionalText(node, field);
        require(!value.isEmpty() && value.length() <= 128,
                field + " must be a non-empty string or integer seed");

        return value;
    }

    private static String name(JsonNode node) {
        return identifier(optionalText(node, "name"));
    }

    static String identifier(String value) {
        require(value.length() <= 128 && value.matches("[A-Za-z0-9_][A-Za-z0-9_.-]*")
                && !value.contains(".."), "Invalid identifier: " + value);

        return value;
    }

    private static void require(boolean valid, String message) {
        if (!valid) {
            throw new IllegalArgumentException(message);
        }
    }

    private int failed(Exception error) {
        lastError = error.getMessage();
        logger.error("Invalid experiment config at {}: {}", configPath, lastError);

        return -1;
    }
}
