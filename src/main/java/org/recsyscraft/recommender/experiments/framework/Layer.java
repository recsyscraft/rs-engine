package org.recsyscraft.recommender.experiments.framework;

import org.recsyscraft.recommender.contracts.ExperimentAssignment;
import org.recsyscraft.recommender.contracts.ParamSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * A shared model for conditional Launch baselines and UID experiment layers.
 */
public class Layer {

    private final List<ExperimentBase> experiments = new ArrayList<>();
    private final Condition condition = new Condition();
    private String name = "";
    private int hashBase;
    private String hashSeed = "";
    private boolean frozen;

    public String getName() {
        return name;
    }

    public void setName(String value) {
        checkMutable();
        name = value;
    }

    public int getHashBase() {
        return hashBase;
    }

    public void setHashBase(int value) {
        checkMutable();
        hashBase = value;
    }

    public String getHashSeed() {
        return hashSeed;
    }

    public void setHashSeed(String value) {
        checkMutable();
        hashSeed = value;
    }

    public Condition getConditions() {
        return condition;
    }

    public void setConditions(Map<String, ?> values) {
        checkMutable();
        condition.setConditions(values);
    }

    public List<ExperimentBase> getExperiments() {
        return Collections.unmodifiableList(experiments);
    }

    public void addExperiment(ExperimentBase experiment) {
        checkMutable();
        experiments.add(experiment);
    }

    public int doExp(RequestContext request, List<Experiment> output, Parameters parameters) {
        apply(request, output, parameters, null, null, false, new ArrayList<>());

        return 0;
    }

    int doExp(RequestContext request,
            List<Experiment> output,
            Parameters parameters,
            String launchLayerName) {
        apply(request, output, parameters, null, "", launchLayerName != null, new ArrayList<>());

        return 0;
    }

    void apply(RequestContext request,
            List<Experiment> output,
            Parameters parameters,
            String domainName,
            String forcedName,
            boolean launch,
            List<ExperimentAssignment> assignments) {
        if (launch) {
            if (!condition.matchReq(request)) {
                return;
            }

            if (experiments.size() != 1 || !(experiments.get(0) instanceof Experiment)
                    || experiments.get(0).getBucketStart() != 0
                    || experiments.get(0).getBucketEnd() != hashBase) {
                throw new IllegalArgumentException(
                        "Launch must contain one full-range experiment: " + name);
            }

            ((Experiment) experiments.get(0)).getParameters()
                    .forEach((key, value) -> parameters.setValue(key,
                            value,
                            ParamSource.launch(name)));
            return;
        }

        Experiment selected = null;
        Integer bucket = null;
        boolean forced = forcedName != null && !forcedName.isEmpty();
        if (forced) {
            for (ExperimentBase candidate : experiments) {
                if (candidate.getName().equals(forcedName)) {
                    selected = (Experiment) candidate;
                    break;
                }
            }

            if (selected == null) {
                throw new IllegalArgumentException(
                        "Forced target does not belong to layer: " + forcedName);
            }

        } else {
            if (!condition.matchReq(request) || request.getUid().isEmpty()) {
                return;
            }

            bucket = RequestContext.getUidHash(request.getUid() + hashSeed, hashBase);
            for (ExperimentBase candidate : experiments) {
                if (candidate.inRange(bucket)) {
                    selected = (Experiment) candidate;
                    break;
                }
            }
        }

        if (selected == null) {
            return;
        }

        Experiment selectedExperiment = selected;
        output.add(selectedExperiment);
        assignments.add(new ExperimentAssignment(domainName,
                name,
                selectedExperiment.getName(),
                bucket,
                forced));
        selectedExperiment.getParameters().forEach((key, value) -> parameters.setValue(key,
                value,
                ParamSource.experiment(name, selectedExperiment.getName())));
    }

    void freeze() {
        for (ExperimentBase experiment : experiments) {
            experiment.freeze();
        }

        condition.freeze();
        frozen = true;
    }

    private void checkMutable() {
        if (frozen) {
            throw new IllegalStateException("Published layer is immutable");
        }
    }
}
