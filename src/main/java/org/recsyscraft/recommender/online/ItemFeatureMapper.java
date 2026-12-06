package org.recsyscraft.recommender.online;

import java.util.List;
import java.util.Map;

/** Converts a user profile and item attributes to the model's ordered input row. */
public interface ItemFeatureMapper {

    List<String> featureNames();

    void validateItem(Map<String, Object> item);

    List<Float> mapRow(Map<String, Object> user, Map<String, Object> item);
}
