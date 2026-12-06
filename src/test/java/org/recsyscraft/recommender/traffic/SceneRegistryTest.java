package org.recsyscraft.recommender.traffic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.recsyscraft.recommender.engine.Request;
import org.recsyscraft.recommender.experiments.framework.MultiLayerExpFramework;

import java.nio.file.Files;
import java.nio.file.Path;

class SceneRegistryTest {

    @TempDir Path directory;

    @Test
    void failedReloadKeepsEveryOldSceneAndExplicitEmptySceneIsUnknown() throws Exception {
        SceneRegistry registry = new SceneRegistry();
        registry.load("classpath:");
        ScenePolicy demo = registry.select(null);
        ScenePolicy related = registry.select("related");
        assertNotSame(demo, related);
        assertNull(registry.select(""));
        Files.writeString(
                directory.resolve("scenes.json"),
                "{\"schema_version\":1,\"default_scene\":\"demo\",\"scenes\":[{\"name\":\"demo\",\"experiment_path\":\"../exp\",\"max_limit\":100}]}");
        assertThrows(IllegalArgumentException.class, () -> registry.load(directory.toString()));
        assertSame(demo, registry.select(null));
        assertSame(related, registry.select("related"));
    }

    @Test
    void sameExperimentNameIsResolvedWithinChosenSceneAndStringWritebackRemains() {
        SceneRegistry registry = new SceneRegistry();
        registry.load("classpath:");
        TrafficSplitter splitter = new TrafficSplitter(new MultiLayerExpFramework(), registry);
        Request demo = new Request();
        demo.set("uid", "same");
        demo.set("exp", "algo_deep");
        Request related = new Request();
        related.set("uid", "same");
        related.set("exp", "algo_deep");
        var first = splitter.split(demo, null);
        var second = splitter.split(related, "related");
        assertEquals(300, first.getParameters().getInt("recall_count", 0));
        assertEquals(60, second.getParameters().getInt("recall_count", 0));
        assertTrue(second.getParameters().getBoolean("related_mode", false));
        assertEquals("60", related.get("recall_count"));
        assertNotEquals(first.getConfigVersion(), second.getConfigVersion());
        assertNotEquals(first.getDomainName(), second.getDomainName());
    }

    @Test
    void sceneConfigurationRejectsDuplicateKeysAndUnknownFields() throws Exception {
        SceneRegistry registry = new SceneRegistry();
        for (String json :
                new String[] {
                    "{\"schema_version\":1,\"schema_version\":1}",
                    "{\"schema_version\":1,\"unexpected\":true}"
                }) {
            Files.writeString(directory.resolve("scenes.json"), json);
            assertThrows(IllegalArgumentException.class, () -> registry.load(directory.toString()));
            assertFalse(registry.isInitialized());
        }
    }

    @Test
    void externalDirectoryLoadsAndPartialReplacementCannotPublish() throws Exception {
        Path exp = Files.createDirectory(directory.resolve("exp"));
        for (String name :
                new String[] {"root.entry.json", "default.parameters.json", "related_algo.json"}) {
            try (var input = getClass().getResourceAsStream("/exp-related/" + name)) {
                assertNotNull(input);
                Files.copy(input, exp.resolve(name));
            }
        }

        String scene = "{\"name\":\"external\",\"experiment_path\":\"exp\",\"max_limit\":50}";
        String header = "{\"schema_version\":1,\"default_scene\":\"external\",\"scenes\":[";
        Files.writeString(directory.resolve("scenes.json"), header + scene + "]}");
        SceneRegistry registry = new SceneRegistry();
        registry.load(directory.toString());
        ScenePolicy original = registry.select(null);
        assertEquals("external", original.getName());
        Files.writeString(
                directory.resolve("scenes.json"),
                header
                        + scene
                        + ",{\"name\":\"broken\",\"experiment_path\":\"missing\",\"max_limit\":50}]}");
        assertThrows(IllegalArgumentException.class, () -> registry.load(directory.toString()));
        assertSame(original, registry.select(null));
        assertNull(registry.select("broken"));
    }
}
