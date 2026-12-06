package org.recsyscraft.recommender.experiments.framework;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.recsyscraft.recommender.contracts.ParamSource;

import java.util.ArrayList;
import java.util.Map;

class ParametersSourceTest {

    private final RequestContext request =
            new RequestContext() {

                public String get(String key, String fallback) {
                    return fallback;
                }

                public String getUid() {
                    return "source-test-user";
                }
            };

    private Layer layer(String name, String expName, String value) {
        Layer layer = new Layer();
        layer.setName(name);
        layer.setHashBase(1);
        Experiment experiment = new Experiment();
        experiment.setName(expName);
        experiment.setBucketStart(0);
        experiment.setBucketEnd(1);
        experiment.setParameter("key", value);
        layer.addExperiment(experiment);

        return layer;
    }

    @Test
    void actualConfigRecordsDefaultLaunchAndExperimentSources() {
        MultiLayerExpFramework framework = new MultiLayerExpFramework();
        assertEquals(0, framework.loadConfig("classpath:exp"));
        Parameters result = framework.doExpForParams(request);
        ParamSource defaults = result.getSource("renderer");
        assertEquals(ParamSource.Type.DEFAULT, defaults.getType());
        assertNull(defaults.getLayerName());
        assertNull(defaults.getExpName());
        assertEquals("default.parameters", defaults.toString());
        ParamSource launch = result.getSource("launcher_version");
        assertEquals(ParamSource.Type.LAUNCH_LAYER, launch.getType());
        assertEquals("launcher", launch.getLayerName());
        assertNull(launch.getExpName());
        assertEquals("launch:launcher", launch.toString());
        ParamSource experiment = result.getSource("algo_type");
        assertEquals(ParamSource.Type.EXPERIMENT, experiment.getType());
        assertEquals("algo_layer", experiment.getLayerName());
        assertEquals("algo_" + result.getValue("algo_type"), experiment.getExpName());
        assertEquals("exp:algo_layer/" + experiment.getExpName(), experiment.toString());
    }

    @Test
    void overridingValueAlsoReplacesItsSource() {
        Parameters result = new Parameters();
        result.setValue("key", "default", ParamSource.defaults());
        layer("launch", "baseline", "baseline").doExp(request, new ArrayList<>(), result, "launch");
        assertEquals("baseline", result.getValue("key"));
        assertEquals(ParamSource.Type.LAUNCH_LAYER, result.getSource("key").getType());
        layer("algo", "treatment", "treatment").doExp(request, new ArrayList<>(), result);
        assertEquals("treatment", result.getValue("key"));
        assertEquals("exp:algo/treatment", result.getSource("key").toString());
        Map<String, ParamSource> sources = result.getParamsSource();
        assertThrows(UnsupportedOperationException.class, () -> sources.clear());
        result.reset();
        assertTrue(result.getParams().isEmpty());
        assertTrue(sources.isEmpty());
        assertNull(result.getSource("key"));
    }

    @Test
    void launchCarrierDoesNotBecomeAnExperimentAssignment() {
        Layer launch = layer("launch", "baseline", "baseline-value");
        Parameters result = new Parameters();
        java.util.List<Experiment> experiments = new ArrayList<>();
        launch.doExp(request, experiments, result, "launch");
        assertEquals("baseline-value", result.getValue("key"));
        assertEquals("launch:launch", result.getSource("key").toString());
        assertTrue(experiments.isEmpty());
    }
}
