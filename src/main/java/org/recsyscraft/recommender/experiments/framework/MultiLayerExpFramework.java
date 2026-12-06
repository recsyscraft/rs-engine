package org.recsyscraft.recommender.experiments.framework;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Validate and freeze before atomic publication; in-flight requests retain old snapshots until GC
 * can reclaim them.
 */
@Component
public class MultiLayerExpFramework {

    private volatile ExperimentConfig curConfig;
    private volatile String lastLoadError = "";

    public static String version() {
        return "1.0.0";
    }

    public int loadConfig(String path) {
        return reloadConfig(path);
    }

    /**
     * Serialize reloads so an earlier load cannot finish later and overwrite a newer publication.
     */
    public synchronized int reloadConfig(String path) {
        ExperimentConfig replacement = new ExperimentConfig();
        int ret = replacement.loadConfig(path);
        if (ret != 0) {
            lastLoadError = replacement.getLastError();

            return ret;
        }

        curConfig = replacement;
        lastLoadError = "";

        return 0;
    }

    public void validateReferences(java.util.function.Consumer<java.util.Map<String, Object>> validator) {
        curConfig.validateReferences(validator);
    }

    public boolean isInitialized() {
        return curConfig != null;
    }

    public String getLastLoadError() {
        return lastLoadError;
    }

    public SplitResult split(RequestContext request) {
        // Capture once: version, experiments, values and sources all belong to this snapshot.
        ExperimentConfig config = curConfig;
        Parameters parameters = new Parameters();
        List<Experiment> experiments = new ArrayList<>();
        if (config == null) {
            return new SplitResult(SplitResult.Status.NOT_INITIALIZED,
                    null,
                    experiments,
                    parameters,
                    false);
        }

        return config.split(request);
    }

    public int doExp(RequestContext request, List<Experiment> output, Parameters parameters) {
        SplitResult result = split(request);
        if (!result.isSuccessful()) {
            return -1;
        }

        output.clear();
        output.addAll(result.getExperiments());
        parameters.reset();
        Parameters values = result.getParameters();
        values.getParams()
                .forEach((key, value) -> parameters.setValue(key, value, values.getSource(key)));

        return 0;
    }

    public List<Experiment> doExp(RequestContext request) {
        return requireSuccess(split(request)).getExperiments();
    }

    public Parameters doExpForParams(RequestContext request) {
        return requireSuccess(split(request)).getParameters();
    }

    private SplitResult requireSuccess(SplitResult result) {
        if (!result.isSuccessful()) {
            throw new IllegalStateException("Experiment split failed: " + result.getStatus());
        }

        return result;
    }
}
