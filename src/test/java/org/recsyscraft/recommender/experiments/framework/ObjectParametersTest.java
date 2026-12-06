package org.recsyscraft.recommender.experiments.framework;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.recsyscraft.recommender.contracts.ParamSource;
import org.recsyscraft.recommender.engine.Request;
import org.recsyscraft.recommender.traffic.TrafficSplitter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

class ObjectParametersTest {

    @TempDir Path directory;

    private TrafficSplitter splitter() throws Exception {
        Files.writeString(
                directory.resolve("default.parameters.json"),
                "{\"chain\":\"default\",\"text\":\"007\",\"large\":5000000000,\"enabled\":true,\"ratio\":0.5,\"shared\":\"default\"}");
        Files.writeString(
                directory.resolve("root.entry.json"),
                "{\"schema_version\":1,\"domain_hash_base\":1,\"domain_hash_seed\":\"root\",\"launch_layers\":[\"launch\"],"
                    + "\"domains\":[{\"name\":\"main\",\"bucket_start\":0,\"bucket_end\":1,\"layers\":[\"algo\"]}]}");
        Files.writeString(
                directory.resolve("launch.json"),
                "{\"schema_version\":1,\"name\":\"launch\",\"hash_base\":1,\"hash_seed\":\"seed\","
                    + "\"experiments\":[{\"name\":\"baseline\",\"bucket_start\":0,\"bucket_end\":1,\"params\":{\"shared\":10,\"launch_count\":20}}]}");
        Files.writeString(
                directory.resolve("algo.json"),
                "{\"schema_version\":1,\"name\":\"algo\",\"hash_base\":1,\"hash_seed\":\"seed\","
                    + "\"experiments\":[{\"name\":\"treatment\",\"bucket_start\":0,\"bucket_end\":1,\"params\":{\"shared\":false,\"exp_ratio\":1.25}}]}");
        TrafficSplitter splitter = new TrafficSplitter(new MultiLayerExpFramework());
        assertEquals(0, splitter.init(directory.toString()));

        return splitter;
    }

    @Test
    void splittingPreservesTypesAndSourcesWhileRequestReceivesStrings() throws Exception {
        Request request = new Request();
        request.set("uid", "user");
        SplitResult result = splitter().split(request);
        assertTrue(result.isSuccessful());
        Parameters parameters = result.getParameters();
        assertEquals("007", parameters.getValue("text"));
        assertEquals(5000000000L, parameters.getValue("large"));
        assertEquals(true, parameters.getValue("enabled"));
        assertEquals(0.5, parameters.getValue("ratio"));
        assertEquals(20, parameters.getValue("launch_count"));
        assertEquals(1.25, parameters.getValue("exp_ratio"));
        assertEquals(false, parameters.getValue("shared"));
        assertEquals(ParamSource.Type.DEFAULT, parameters.getSource("large").getType());
        assertEquals("launch:launch", parameters.getSource("launch_count").toString());
        assertEquals("exp:algo/treatment", parameters.getSource("shared").toString());
        assertEquals("5000000000", request.get("large"));
        assertEquals("true", request.get("enabled"));
        assertEquals("0.5", request.get("ratio"));
        assertEquals("20", request.get("launch_count"));
        assertEquals("1.25", request.get("exp_ratio"));
        assertEquals("false", request.get("shared"));
        request.set("shared", "client-change");
        assertEquals(false, parameters.getValue("shared"));
    }

    @Test
    void experimentContainsOnlyRawValuesAndPublishedMapCannotBeChanged() throws Exception {
        Request request = new Request();
        request.set("uid", "user");
        Experiment experiment =
                splitter().split(request).getExperiments().stream()
                        .filter(exp -> exp.getName().equals("treatment"))
                        .findFirst()
                        .orElseThrow();
        Map<String, Object> values = experiment.getParameters();
        assertEquals(Map.of("shared", false, "exp_ratio", 1.25), values);
        assertThrows(UnsupportedOperationException.class, () -> values.put("shared", 1));
        assertThrows(IllegalStateException.class, () -> experiment.setParameter("shared", 1));
    }

    @Test
    void parametersSnapshotKeepsValuesAndSourcesIndependentOfLaterChanges() {
        Parameters original = new Parameters();
        original.setValue("count", 7, ParamSource.defaults());
        original.setValue("enabled", true, ParamSource.launch("launch"));
        Parameters snapshot = original.immutableCopy();
        original.setValue("count", 9L, ParamSource.experiment("algo", "new"));
        original.reset();
        assertEquals(7, snapshot.getValue("count"));
        assertEquals(true, snapshot.getValue("enabled"));
        assertEquals(ParamSource.Type.DEFAULT, snapshot.getSource("count").getType());
        assertThrows(IllegalStateException.class, () -> snapshot.setValue("count", 10));
        assertThrows(UnsupportedOperationException.class, () -> snapshot.getParams().clear());
    }

    @Test
    void replacingObjectWithoutSourceClearsPreviousSource() {
        Parameters parameters = new Parameters();
        assertNull(parameters.getValue("missing"));
        parameters.setValue("value", 1, ParamSource.defaults());
        parameters.setValue("value", false);
        assertEquals(false, parameters.getValue("value"));
        assertNull(parameters.getSource("value"));
    }
}
