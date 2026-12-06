package org.recsyscraft.recommender.experiments.framework;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * A mutually exclusive UID range containing ordered, independent experiment layers.
 */
public class Domain extends ExperimentBase {

    private final List<Layer> layers = new ArrayList<>();
    private final Set<String> domainParams = new HashSet<>();
    private final Set<String> domainExps = new HashSet<>();

    public boolean hasExp(String expId) {
        return domainExps.contains(expId);
    }

    public void addLayer(Layer layer) {
        checkMutable();
        layers.add(layer);
    }

    public List<Layer> getLayers() {
        return Collections.unmodifiableList(layers);
    }

    public Set<String> getDomainParams() {
        return Collections.unmodifiableSet(domainParams);
    }

    public Set<String> getDomainExps() {
        return Collections.unmodifiableSet(domainExps);
    }

    void recordParameter(String key) {
        checkMutable();
        domainParams.add(key);
    }

    void recordExperiment(String exp) {
        checkMutable();
        domainExps.add(exp);
    }

    @Override
    void freeze() {
        layers.forEach(Layer::freeze);
        super.freeze();
    }
}
