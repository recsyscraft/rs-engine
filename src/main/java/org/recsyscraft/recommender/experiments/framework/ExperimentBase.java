package org.recsyscraft.recommender.experiments.framework;

/**
 * Base class for bucket-ranged definitions.
 *
 * <p>Experiment and Domain extend this class to store names and bucket_start/end ranges. The
 * containing Layer owns experiment admission conditions.
 */
public abstract class ExperimentBase {

    private boolean frozen;

    protected void checkMutable() {
        if (frozen) {
            throw new IllegalStateException("Published experiment is immutable");
        }
    }

    void freeze() {
        frozen = true;
    }

    protected String name = "";
    protected int bucketStart = 0;
    protected int bucketEnd = 0;

    public ExperimentBase() {
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        checkMutable();
        this.name = name;
    }

    /**
     * Checks whether a bucket belongs to this range.
     */
    public boolean inRange(int bucket) {
        return bucket >= bucketStart && bucket < bucketEnd;
    }

    public int getBucketStart() {
        return bucketStart;
    }

    public void setBucketStart(int bucketStart) {
        checkMutable();
        this.bucketStart = bucketStart;
    }

    public int getBucketEnd() {
        return bucketEnd;
    }

    public void setBucketEnd(int bucketEnd) {
        checkMutable();
        this.bucketEnd = bucketEnd;
    }
}
