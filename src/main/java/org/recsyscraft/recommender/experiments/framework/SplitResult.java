package org.recsyscraft.recommender.experiments.framework;

import org.recsyscraft.recommender.contracts.ExperimentAssignment;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Immutable allocation result with parameter sources and the configuration version used.
 */
public final class SplitResult {

    public enum Status {
        SUCCESS, ANONYMOUS, UNKNOWN_EXPERIMENT, INVALID_FORCED_EXPERIMENTS, NOT_INITIALIZED, ERROR
    }

    private final Status status;
    private final String configVersion;
    private final List<Experiment> experiments;
    private final Parameters parameters;
    private final boolean forcedExperimentMatched;
    private final List<ExperimentAssignment> assignments;
    private final String domainName;
    private final Integer domainBucket;

    SplitResult(Status status,
            String version,
            List<Experiment> experiments,
            Parameters parameters,
            boolean forcedExperimentMatched) {
        this(status,
                version,
                experiments,
                parameters,
                forcedExperimentMatched,
                List.of(),
                null,
                null);
    }

    SplitResult(Status status,
            String version,
            List<Experiment> experiments,
            Parameters parameters,
            boolean forcedExperimentMatched,
            List<ExperimentAssignment> assignments,
            String domainName,
            Integer domainBucket) {
        this.assignments = List.copyOf(assignments);
        this.domainName = domainName;
        this.domainBucket = domainBucket;
        this.status = status;
        this.configVersion = version;
        this.experiments = Collections.unmodifiableList(new ArrayList<>(experiments));
        this.parameters = parameters.immutableCopy();
        this.forcedExperimentMatched = forcedExperimentMatched;
    }

    public List<ExperimentAssignment> getAssignments() {
        return assignments;
    }

    public String getDomainName() {
        return domainName;
    }

    public Integer getDomainBucket() {
        return domainBucket;
    }

    public boolean isForced() {
        return forcedExperimentMatched;
    }

    public Status getStatus() {
        return status;
    }

    public String getConfigVersion() {
        return configVersion;
    }

    public List<Experiment> getExperiments() {
        return experiments;
    }

    public Parameters getParameters() {
        return parameters;
    }

    public boolean isForcedExperimentMatched() {
        return forcedExperimentMatched;
    }

    public boolean isSuccessful() {
        return status == Status.SUCCESS || status == Status.ANONYMOUS;
    }
}
