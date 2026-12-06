package org.recsyscraft.recommender.configuration;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.recsyscraft.recommender.engine.ProcessorFactory;
import org.recsyscraft.recommender.engine.RenderFactory;
import org.recsyscraft.recommender.engine.Request;
import org.recsyscraft.recommender.experiments.framework.MultiLayerExpFramework;
import org.recsyscraft.recommender.processors.DefaultProcessor;
import org.recsyscraft.recommender.processors.VarietyProcessor;
import org.recsyscraft.recommender.renderers.JsonRenderer;
import org.recsyscraft.recommender.traffic.SceneRegistry;
import org.recsyscraft.recommender.traffic.TrafficSplitter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

class ConfigLifecycleTest {

    @TempDir Path directory;

    ConfigLoader loader() {
        return new ConfigLoader(
                new ProcessorFactory(List.of(new DefaultProcessor(), new VarietyProcessor())),
                new RenderFactory(List.of(new JsonRenderer())),
                directory.toString(),
                directory.resolve("chains").toString());
    }

    void fixture() throws Exception {
        Path resources = Path.of("src/main/resources");
        try (java.util.stream.Stream<Path> paths = Files.walk(resources)) {
            for (Path path : (Iterable<Path>) paths::iterator) {
                Path target = directory.resolve(resources.relativize(path));
                if (Files.isDirectory(path)) {
                    Files.createDirectories(target);
                } else if (path.toString().endsWith(".json")) {
                    Files.copy(path, target);
                }
            }
        }
    }

    @Test
    void sameBytesAcrossInstancesHaveSameContentButDistinctReleases() throws Exception {
        fixture();
        ConfigLoader loader = loader();
        ServingSnapshot first = loader.reload();
        ServingSnapshot second = loader.reload();
        ServingSnapshot other = loader().reload();
        assertEquals(
                first.version().get("content_version"), second.version().get("content_version"));
        assertEquals(
                first.version().get("content_version"), other.version().get("content_version"));
        assertNotEquals(
                first.version().get("release_version"), second.version().get("release_version"));
        assertDoesNotThrow(() -> java.time.Instant.parse(first.version().get("published_at")));
        assertThrows(UnsupportedOperationException.class, () -> first.version().put("x", "y"));
    }

    @Test
    void invalidReferencesAndMalformedReloadRetainWholeSnapshot() throws Exception {
        fixture();
        ConfigLoader loader = loader();
        ServingSnapshot first = loader.reload();
        Path layer = directory.resolve("exp/algo_layer.json");
        String valid = Files.readString(layer);
        Files.writeString(layer, valid.replace("experimental", "missing"));
        assertThrows(IllegalArgumentException.class, loader::reload);
        assertSame(first, loader.current());
        Files.writeString(layer, valid);
        Files.writeString(directory.resolve("chains/default.json"), "{");
        assertThrows(IllegalArgumentException.class, loader::reload);
        assertSame(first, loader.current());
    }

    @Test
    void initialFailureNeverBecomesReady() {
        ConfigLoader loader = loader();
        assertThrows(IllegalArgumentException.class, loader::reload);
        assertFalse(loader.isReady());
        assertNull(loader.current());
    }

    @Test
    void capturedRequestKeepsOldTrafficAndPlanAcrossReload() throws Exception {
        fixture();
        ConfigLoader loader = loader();
        ServingSnapshot first = loader.reload();
        TrafficSplitter splitter =
                new TrafficSplitter(new MultiLayerExpFramework(), new SceneRegistry());
        CountDownLatch captured = new CountDownLatch(1), resume = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<String> request =
                    executor.submit(
                            () -> {
                                ServingSnapshot snapshot = loader.current();
                                captured.countDown();
                                if (!resume.await(5, TimeUnit.SECONDS)) {
                                    throw new IllegalStateException("Test timed out");
                                }

                                Request input = new Request();
                                String chain =
                                        snapshot.split(splitter, input, null)
                                                .getParameters()
                                                .getString("chain", "");
                                assertSame(first.chain(chain), snapshot.chain(chain));

                                return chain;
                            });
            assertTrue(captured.await(5, TimeUnit.SECONDS));
            Path defaults = directory.resolve("exp/default.parameters.json");
            Files.writeString(
                    defaults, Files.readString(defaults).replace("default", "experimental"));
            ServingSnapshot second = loader.reload();
            resume.countDown();
            assertEquals("default", request.get(5, TimeUnit.SECONDS));
            assertEquals(
                    "experimental",
                    second.split(splitter, new Request(), null)
                            .getParameters()
                            .getString("chain", ""));
            assertNotEquals(
                    first.version().get("content_version"),
                    second.version().get("content_version"));
        } finally {
            resume.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void removedChainAndInvalidRendererCannotPublish() throws Exception {
        fixture();
        ConfigLoader loader = loader();
        ServingSnapshot first = loader.reload();
        Files.delete(directory.resolve("chains/experimental.json"));
        assertThrows(IllegalArgumentException.class, loader::reload);
        assertSame(first, loader.current());
        fixtureRestoreChain();
        Files.writeString(
                directory.resolve("exp-related/default.parameters.json"),
                "{\"chain\":\"related\",\"renderer\":\"missing\"}");
        assertThrows(IllegalArgumentException.class, loader::reload);
        assertSame(first, loader.current());
    }

    @Test
    void compatibleChainPublicationAndEmptyControlInheritNewLaunch() throws Exception {
        fixture();
        ConfigLoader loader = loader();
        loader.reload();
        Path next = directory.resolve("chains/next.json");
        Files.writeString(
                next,
                Files.readString(directory.resolve("chains/default.json"))
                        .replace("\"default\"", "\"next\""));
        // Add the target before referencing it.
        loader.reload();
        Path defaults = directory.resolve("exp/default.parameters.json");
        Files.writeString(defaults, Files.readString(defaults).replace("default", "next"));
        // Clear the old reference before removal.
        loader.reload();
        Files.delete(directory.resolve("chains/default.json"));
        assertNull(loader.reload().chain("default"));
        com.fasterxml.jackson.databind.ObjectMapper mapper =
                new com.fasterxml.jackson.databind.ObjectMapper();
        Path layer = directory.resolve("exp/algo_layer.json");
        com.fasterxml.jackson.databind.JsonNode root = mapper.readTree(Files.readString(layer));
        ((com.fasterxml.jackson.databind.node.ObjectNode) root.path("experiments").get(0))
                .set("params", mapper.createObjectNode());
        Files.writeString(layer, mapper.writeValueAsString(root));
        TrafficSplitter splitter =
                new TrafficSplitter(new MultiLayerExpFramework(), new SceneRegistry());
        Request request = new Request();
        request.set("exp", "algo_base");
        assertEquals(
                200,
                loader.reload()
                        .split(splitter, request, null)
                        .getParameters()
                        .getParams()
                        .get("recall_count"));
        Path launch = directory.resolve("exp/launcher.json");
        Files.writeString(launch, Files.readString(launch).replace("200", "250"));
        Request after = new Request();
        after.set("exp", "algo_base");
        org.recsyscraft.recommender.contracts.TrafficResult result =
                loader.reload().split(splitter, after, null);
        assertEquals(250, result.getParameters().getParams().get("recall_count"));
        assertEquals(List.of("algo_base"), result.getExperimentIds());
        // Retire the experiment only after publishing its desired baseline.
        ((com.fasterxml.jackson.databind.node.ArrayNode) root.path("experiments")).remove(0);
        Files.writeString(layer, mapper.writeValueAsString(root));
        assertTrue(loader.reload().split(splitter, new Request(), null).isSuccessful());
    }

    void fixtureRestoreChain() throws Exception {
        Files.copy(
                Path.of("src/main/resources/chains/experimental.json"),
                directory.resolve("chains/experimental.json"));
    }
}
