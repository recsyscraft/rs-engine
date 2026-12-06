package org.recsyscraft.recommender.configuration;

import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;

/**
 * Captures bytes once, before parsing or publishing. Supports classpath and local directories.
 */
public final class ConfigSource {

    private final String base;

    public ConfigSource(String directory) {
        String path = directory.replace('\\', '/');
        if (!path.startsWith("classpath:") && !path.startsWith("file:")) {
            path = "file:" + path;
        }

        base = path.replaceAll("/+$", "") + "/";
    }

    public byte[] read(String relative) throws Exception {
        try (InputStream input = new PathMatchingResourcePatternResolver().getResource(
                base + relative).getInputStream()) {
            return input.readAllBytes();
        }
    }

    public Map<String, byte[]> directory(String relative) throws Exception {
        Map<String, byte[]> files = new TreeMap<>();
        for (Resource resource : new PathMatchingResourcePatternResolver().getResources(
                base + (relative.isEmpty() ? "" : relative + "/") + "*.json")) {
            try (InputStream input = resource.getInputStream()) {
                if (files.putIfAbsent(resource.getFilename(), input.readAllBytes()) != null) {
                    throw new IllegalArgumentException("Duplicate configuration resource");
                }
            }
        }

        if (files.isEmpty()) {
            throw new IllegalArgumentException("Empty configuration directory: " + relative);
        }

        return files;
    }

    static void write(Path root, String directory, Map<String, byte[]> files) throws Exception {
        Path target = root.resolve(directory).normalize();
        if (!target.startsWith(root)) {
            throw new IllegalArgumentException("Configuration path escapes root");
        }

        Files.createDirectories(target);
        for (Map.Entry<String, byte[]> file : files.entrySet()) {
            Files.write(target.resolve(file.getKey()), file.getValue());
        }
    }
}
