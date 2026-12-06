package org.recsyscraft.recommender.recall;

import org.recsyscraft.recommender.contracts.JsonValues;

import java.util.Map;

/**
 * Immutable cross-thread source result; source scores remain separate from ranking scores.
 */
public final class RecallItem {

    private final String id;
    private final double score;
    private final Map<String, Object> fields;

    public RecallItem(String id, double score, Map<String, Object> fields) {
        if (id == null || id.isBlank() || !Double.isFinite(score)) {
            throw new IllegalArgumentException("Invalid recall item");
        }

        if (fields.keySet().stream().anyMatch(java.util.Set.of("id",
                "score",
                "recall_sources",
                "recall_scores")::contains)) {
            throw new IllegalArgumentException("Reserved recall field");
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

    public Map<String, Object> getFields() {
        return fields;
    }
}
