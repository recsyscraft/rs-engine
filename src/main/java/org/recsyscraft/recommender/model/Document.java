package org.recsyscraft.recommender.model;

import java.util.HashMap;
import java.util.Map;

/**
 * Recommendation document model. Stores generic fields and weighted keyword fields.
 */
public class Document {

    private final String id;
    private double score;
    private final Map<String, Object> fields = new HashMap<>();
    private final Map<String, Map<String, Double>> weightedFields = new HashMap<>();

    public Document(String id) {
        this.id = id;
    }

    public String getId() {
        return id;
    }

    public double getScore() {
        return score;
    }

    public void setScore(double score) {
        this.score = score;
    }

    public boolean hasField(String name) {
        return fields.containsKey(name);
    }

    public String getFieldAsString(String name) {
        Object v = fields.get(name);

        return v == null ? "" : v.toString();
    }

    public double getFieldAsDouble(String name) {
        Object v = fields.get(name);
        if (v == null) {
            return 0.0;
        }

        if (v instanceof Number) {
            return ((Number) v).doubleValue();
        }

        try {
            return Double.parseDouble(v.toString());
        } catch (NumberFormatException e) {
            return 0.0;
        }
    }

    public int getFieldAsInt(String name) {
        Object v = fields.get(name);
        if (v == null) {
            return 0;
        }

        if (v instanceof Number) {
            return ((Number) v).intValue();
        }

        try {
            return Integer.parseInt(v.toString());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public long getFieldAsLong(String name) {
        Object v = fields.get(name);
        if (v == null) {
            return 0L;
        }

        if (v instanceof Number) {
            return ((Number) v).longValue();
        }

        try {
            return Long.parseLong(v.toString());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    public void setField(String name, Object value) {
        fields.put(name, value);
    }

    /**
     * Returns the document field map.
     */
    public Map<String, Object> getFields() {
        return fields;
    }

    /**
     * Returns weighted keywords for the specified version.
     */
    public Map<String, Double> getWeightedField(String version) {
        return weightedFields.getOrDefault(version, new HashMap<>());
    }

    public void setWeightedField(String version, Map<String, Double> weights) {
        weightedFields.put(version, weights);
    }
}
