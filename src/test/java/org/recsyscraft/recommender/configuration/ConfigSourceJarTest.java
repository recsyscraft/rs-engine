package org.recsyscraft.recommender.configuration;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

class ConfigSourceJarTest {

    @TempDir Path directory;

    @Test
    void emptyRelativeDirectoryLoadsResourcesInsideAJar() throws Exception {
        Path archive = directory.resolve("configuration.jar");
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(archive))) {
            jar.putNextEntry(new JarEntry("jar-fixture/"));
            jar.closeEntry();
            jar.putNextEntry(new JarEntry("jar-fixture/example.json"));
            jar.write("{}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            jar.closeEntry();
        }

        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        try (URLClassLoader loader =
                new URLClassLoader(new java.net.URL[] {archive.toUri().toURL()}, previous)) {
            Thread.currentThread().setContextClassLoader(loader);
            java.util.Map<String, byte[]> files =
                    new ConfigSource("classpath:jar-fixture").directory("");
            assertEquals(java.util.Set.of("example.json"), files.keySet());
            assertArrayEquals(
                    "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    files.get("example.json"));
        } finally {
            Thread.currentThread().setContextClassLoader(previous);
        }
    }
}
