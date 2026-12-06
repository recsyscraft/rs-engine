package org.recsyscraft.recommender.contracts;

/**
 * Actual ordinary-layer membership, separate from final parameter sources.
 */
public final class ExperimentAssignment {

    private final String domainName;
    private final String layerName;
    private final String expName;
    private final Integer bucket;
    private final boolean forced;

    public ExperimentAssignment(
            String domainName, String layerName, String expName, Integer bucket, boolean forced) {
        this.domainName = domainName;
        this.layerName = layerName;
        this.expName = expName;
        this.bucket = bucket;
        this.forced = forced;
    }

    public String getDomainName() {
        return domainName;
    }

    public String getLayerName() {
        return layerName;
    }

    public String getExpName() {
        return expName;
    }

    @com.fasterxml.jackson.annotation.JsonInclude(
            com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
    public Integer getBucket() {
        return bucket;
    }

    public boolean isForced() {
        return forced;
    }
}
