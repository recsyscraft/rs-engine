package org.recsyscraft.recommender.configuration;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.recsyscraft.recommender.engine.ChainFactory;
import org.recsyscraft.recommender.engine.ProcessorFactory;
import org.recsyscraft.recommender.engine.RenderFactory;
import org.recsyscraft.recommender.traffic.SceneRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Map;
import java.util.TreeMap;

/**
 * Serial full-load publication. A failed attempt cannot change the current serving snapshot.
 */
@Component
public class ConfigLoader {

    private static final org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(ConfigLoader.class);

    private final ProcessorFactory processors;
    private final RenderFactory renderers;
    private final String scenesPath;
    private final String chainsPath;
    private volatile ServingSnapshot current;

    public ConfigLoader(ProcessorFactory processors,
            RenderFactory renderers,
            @Value("${rsengine.scenes.config-path:classpath:}") String scenesPath,
            @Value("${rsengine.chain.config-path:classpath:chains}") String chainsPath) {
        this.processors = processors;
        this.renderers = renderers;
        this.scenesPath = scenesPath;
        this.chainsPath = chainsPath;
    }

    public ServingSnapshot current() {
        return current;
    }

    public boolean isReady() {
        return current != null;
    }

    public synchronized ServingSnapshot reload() {
        Path staging = null;
        try {
            ConfigSource source = new ConfigSource(scenesPath);
            Map<String, byte[]> captured = new TreeMap<>();
            byte[] sceneBytes = source.read("scenes.json");
            captured.put("scenes.json", sceneBytes);
            ObjectMapper mapper = new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
            JsonNode root = mapper.readTree(sceneBytes);

            for (JsonNode scene : root.path("scenes")) {
                String path = scene.path("experiment_path").asText();
                if (!path.matches("[A-Za-z0-9_.-]+(/[A-Za-z0-9_.-]+)*") || java.util.Arrays.stream(
                        path.split("/")).anyMatch(p -> p.equals(".") || p.equals(".."))) {
                    throw new IllegalArgumentException("Invalid experiment_path");
                }

                for (Map.Entry<String, byte[]> file : source.directory(path).entrySet()) {
                    captured.put("traffic/" + path + "/" + file.getKey(), file.getValue());
                }
            }

            Map<String, byte[]> chainBytes = new ConfigSource(chainsPath).directory("");
            chainBytes.forEach((name, bytes) -> captured.put("chains/" + name, bytes));
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (Map.Entry<String, byte[]> file : captured.entrySet()) {
                byte[] name = file.getKey().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                digest.update(java.nio.ByteBuffer.allocate(4).putInt(name.length).array());
                digest.update(name);
                digest.update(java.nio.ByteBuffer.allocate(4).putInt(file.getValue().length)
                        .array());
                digest.update(file.getValue());
            }

            StringBuilder hash = new StringBuilder();
            for (byte value : digest.digest()) {
                hash.append(String.format("%02x", value & 255));
            }

            staging = Files.createTempDirectory("rsengine-config-");
            Path trafficDirectory = Files.createDirectories(staging.resolve("traffic"));
            Files.write(trafficDirectory.resolve("scenes.json"), sceneBytes);
            for (JsonNode scene : root.path("scenes")) {
                String path = scene.path("experiment_path").asText();
                Map<String, byte[]> files = new TreeMap<>();
                String prefix = "traffic/" + path + "/";
                captured.forEach((name, bytes) -> {
                    if (name.startsWith(prefix)) {
                        files.put(name.substring(prefix.length()), bytes);
                    }
                });
                ConfigSource.write(trafficDirectory, path, files);
            }

            Path chainDirectory = staging.resolve("chains");
            ConfigSource.write(staging, "chains", chainBytes);
            ChainFactory chains = new ChainFactory(processors, renderers);
            if (chains.loadConfig(chainDirectory.toString()) != 0) {
                throw new IllegalArgumentException(chains.getLastLoadError());
            }

            SceneRegistry scenes = new SceneRegistry();
            scenes.load(trafficDirectory.toString());
            new ConfigValidator().validate(scenes, chains, renderers);
            ServingSnapshot replacement = new ServingSnapshot(scenes, chains, hash.toString());
            current = replacement;
            logger.info("CONFIG_PUBLISHED content_version={} release_version={} published_at={}",
                    replacement.version().get("content_version"),
                    replacement.version().get("release_version"),
                    replacement.version().get("published_at"));

            return replacement;
        } catch (Exception error) {
            logger.warn("CONFIG_REJECTED keeping_previous={}", current != null, error);
            throw new IllegalArgumentException("Configuration reload rejected", error);
        } finally {
            if (staging != null) {
                try (java.util.stream.Stream<Path> paths = Files.walk(staging)) {
                    paths.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                        try {
                            Files.delete(path);
                        } catch (java.io.IOException error) {
                            path.toFile().deleteOnExit();
                        }
                    });
                } catch (java.io.IOException ignored) {
                    staging.toFile().deleteOnExit();
                }
            }
        }
    }
}
