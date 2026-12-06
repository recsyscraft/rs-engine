package org.recsyscraft.recommender.contracts;

import java.util.List;
import java.util.stream.Collectors;

/**
 * Service-neutral traffic result; no experiment configuration entities cross this boundary.
 */
public final class TrafficResult {

    public enum Status {
        SUCCESS, ANONYMOUS, UNKNOWN_SCENE, INVALID_LIMIT, UNKNOWN_EXPERIMENT, INVALID_FORCED_EXPERIMENTS, NOT_INITIALIZED, ERROR
    }

    private final java.util.Map<String, String> servingVersion;

    public java.util.Map<String, String> getServingVersion() {
        return servingVersion;
    }

    public TrafficResult withServingVersion(java.util.Map<String, String> version) {
        return new TrafficResult(scene,
                status.name(),
                configVersion,
                parameters,
                assignments,
                domainName,
                domainBucket,
                forced,
                version);
    }

    private final String scene;
    private final Status status;
    private final String configVersion;
    private final ParameterSnapshot parameters;
    private final List<ExperimentAssignment> assignments;
    private final String domainName;
    private final Integer domainBucket;
    private final boolean forced;

    public TrafficResult(String scene,
            String status,
            String configVersion,
            ParameterSnapshot parameters,
            List<ExperimentAssignment> assignments,
            String domainName,
            Integer domainBucket,
            boolean forced) {
        this(scene,
                status,
                configVersion,
                parameters,
                assignments,
                domainName,
                domainBucket,
                forced,
                java.util.Map.of());
    }

    private TrafficResult(String scene,
            String status,
            String configVersion,
            ParameterSnapshot parameters,
            List<ExperimentAssignment> assignments,
            String domainName,
            Integer domainBucket,
            boolean forced,
            java.util.Map<String, String> servingVersion) {
        this.servingVersion = java.util.Map.copyOf(servingVersion);
        this.scene = scene;
        this.status = Status.valueOf(status);
        this.configVersion = configVersion;
        this.parameters = parameters;
        this.assignments = List.copyOf(assignments);
        this.domainName = domainName;
        this.domainBucket = domainBucket;
        this.forced = forced;
    }

    public static TrafficResult failure(String scene, String status) {
        return new TrafficResult(scene,
                status,
                null,
                ParameterSnapshot.empty(),
                List.of(),
                null,
                null,
                false);
    }

    public String getScene() {
        return scene;
    }

    public Status getStatus() {
        return status;
    }

    public String getConfigVersion() {
        return configVersion;
    }

    public ParameterSnapshot getParameters() {
        return parameters;
    }

    public List<ExperimentAssignment> getAssignments() {
        return assignments;
    }

    public List<String> getExperimentIds() {
        return assignments.stream().map(ExperimentAssignment::getExpName)
                .collect(Collectors.toUnmodifiableList());
    }

    public String getDomainName() {
        return domainName;
    }

    public Integer getDomainBucket() {
        return domainBucket;
    }

    public boolean isForced() {
        return forced;
    }

    public boolean isForcedExperimentMatched() {
        return forced;
    }

    public boolean isSuccessful() {
        return status == Status.SUCCESS || status == Status.ANONYMOUS;
    }
}
