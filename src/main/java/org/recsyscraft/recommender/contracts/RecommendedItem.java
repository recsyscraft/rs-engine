package org.recsyscraft.recommender.contracts;

import com.fasterxml.jackson.annotation.JsonAnyGetter;

import java.util.Map;

/**
 * Immutable, whitelisted delivery item. Fields cannot replace id or score.
 */
public final class RecommendedItem {

    private final String id;
    private final double score;
    private final Map<String, Object> fields;

    public RecommendedItem(String id, double score, Map<String, Object> fields) {
        if (id == null || id.isBlank() || !Double.isFinite(score) || fields.containsKey("id")
                || fields.containsKey("score")) {
            throw new IllegalArgumentException("Invalid delivery item");
        }

        this.id = id;
        this.score = score;
        this.fields = JsonValues.freezeMap(fields);
    }

    public String getId() {
        return id;
    }

    public double getScore() {
        return score;
    }

    @JsonAnyGetter
    public Map<String, Object> getFields() {
        return fields;
    }
}
