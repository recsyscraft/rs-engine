package org.recsyscraft.recommender.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.recsyscraft.recommender.renderers.JsonRenderer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

class ChainFactoryTest {

    @TempDir Path directory;

    private final Processor processor =
            new Processor() {

                public String getName() {
                    return "noop";
                }

                public int process(ExecutionContext context, Result result) {
                    return 0;
                }

                public void validateConfig(Map<String, Object> config) {
                    if (!Set.of("mode", "nested", "items", "large", "flag", "ratio")
                            .containsAll(config.keySet())) {
                        throw new IllegalArgumentException("Unknown noop field");
                    }

                    if (config.containsKey("mode") && !(config.get("mode") instanceof String)) {
                        throw new IllegalArgumentException("Expected string mode");
                    }
                }
            };

    private ChainFactory factory() {
        return new ChainFactory(
                new ProcessorFactory(List.of(processor)),
                new RenderFactory(List.of(new JsonRenderer())));
    }

    private String config(String nodes) {
        return "{\"schema_version\":1,\"name\":\"test\",\"renderer\":\"json_renderer\",\"processors\":"
                + nodes
                + "}";
    }

    private Path configDirectory(String json) throws Exception {
        Path folder = Files.createTempDirectory(directory, "chains");
        Files.writeString(folder.resolve("test.json"), json);

        return folder;
    }

    @Test
    void nodeConfigurationPreservesJsonTypesAndNestedNull() throws Exception {
        ChainFactory factory = factory();
        String json =
                config(
                        "[{\"name\":\"noop\",\"config\":{\"large\":5000000000,\"flag\":true,\"ratio\":0.5,\"nested\":{\"x\":null},\"items\":[1,\"s\",null]}}]");
        assertEquals(0, factory.loadConfig(configDirectory(json).toString()));

        ChainPlan plan = factory.getChain("test");
        Map<String, Object> values = plan.getNodes().get(0).getConfig();
        assertEquals(5000000000L, values.get("large"));
        assertEquals(true, values.get("flag"));
        assertEquals(0.5, values.get("ratio"));
        assertTrue(((Map<?, ?>) values.get("nested")).containsKey("x"));
        assertNull(((List<?>) values.get("items")).get(2));
        assertFalse(plan.getVersion().isEmpty());
    }

    @Test
    void badConfigurationsAndOldFormatsNeverReplacePublishedPlan() throws Exception {
        ChainFactory factory = factory();
        String valid = config("[{\"name\":\"noop\",\"config\":{}}]");
        assertEquals(0, factory.loadConfig(configDirectory(valid).toString()));
        ChainPlan original = factory.getChain("test");
        String[] bad = {
            "[]",
            "{\"processors\":[\"noop\"]}",
            valid + " {}",
            valid.replace("\"schema_version\":1", "\"schema_version\":2"),
            valid.replace("\"name\":\"test\"", "\"name\":\"other\""),
            valid.replace("\"schema_version\":1", "\"schema_version\":1,\"schema_version\":1"),
            config("[]"),
            config("[\"noop\"]"),
            config("[null]"),
            config("[{\"name\":\"noop\"}]"),
            config("[{\"name\":\"noop\",\"config\":[]}]"),
            config("[{\"name\":\"missing\",\"config\":{}}]"),
            config("[{\"name\":\"noop\",\"config\":{}},{\"name\":\"noop\",\"config\":{}}]"),
            config("[{\"name\":\"noop\",\"config\":{},\"unknown\":1}]"),
            config("[{\"name\":\"noop\",\"config\":{\"timeout_ms\":0}}]"),
            config("[{\"name\":\"noop\",\"config\":{\"timeout_ms\":1.5}}]"),
            config("[{\"name\":\"noop\",\"config\":{\"timeout_ms\":null}}]"),
            config("[{\"name\":\"noop\",\"config\":{\"timeout_ms\":2147483648}}]"),
            config("[{\"name\":\"noop\",\"config\":{\"unsupported\":true}}]"),
            config("[{\"name\":\"noop\",\"config\":{\"mode\":3}}]"),
            valid.replace("json_renderer", "missing"),
            valid.replace("\"schema_version\":1", "\"schema_version\":1,\"sub_chains\":{}"),
            valid.replace("\"schema_version\":1", "\"schema_version\":1,\"processor_params\":{}")
        };
        for (String json : bad) {
            assertEquals(-1, factory.loadConfig(configDirectory(json).toString()), json);
            assertSame(original, factory.getChain("test"), json);
            assertFalse(factory.getLastLoadError().isEmpty());
        }
    }

    @Test
    void partialDirectoryFailureAndSuccessfulReloadKeepOldReferencesUsable() throws Exception {
        ChainFactory factory = factory();
        Path folder =
                configDirectory(config("[{\"name\":\"noop\",\"config\":{\"mode\":\"old\"}}]"));
        assertEquals(0, factory.loadConfig(folder.toString()));
        ChainPlan original = factory.getChain("test");
        Files.writeString(
                folder.resolve("test.json"),
                config("[{\"name\":\"noop\",\"config\":{\"mode\":\"new\"}}]"));
        Files.writeString(folder.resolve("broken.json"), "{}");
        assertEquals(-1, factory.loadConfig(folder.toString()));
        assertSame(original, factory.getChain("test"));
        Files.delete(folder.resolve("broken.json"));
        assertEquals(0, factory.loadConfig(folder.toString()));
        assertNotSame(original, factory.getChain("test"));
        assertNotEquals(original.getVersion(), factory.getChain("test").getVersion());
        assertEquals("old", original.getNodes().get(0).getConfig().get("mode"));
        assertEquals("new", factory.getChain("test").getNodes().get(0).getConfig().get("mode"));
        Execution execution = new Execution(original);
        assertEquals(
                0, execution.execute(new ExecutionContext(new Request(), execution), new Result()));
    }

    @Test
    void documentedChainExamplesLoadWithAutomaticRegistryNames() {
        ChainFactory factory =
                new ChainFactory(
                        new ProcessorFactory(
                                List.of(
                                        new org.recsyscraft.recommender.processors
                                                .VarietyProcessor(),
                                        new org.recsyscraft.recommender.processors
                                                .DefaultProcessor())),
                        new RenderFactory(List.of(new JsonRenderer())));
        assertEquals(0, factory.loadConfig("file:docs/contracts/v1/examples/chains"));
        assertEquals("variety_processor", factory.getChain("default").getNodes().get(0).getName());
        assertEquals(
                20, factory.getChain("default").getNodes().get(0).getConfig().get("timeout_ms"));
    }
}
