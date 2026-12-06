package org.recsyscraft.recommender.online;

import org.recsyscraft.recommender.contracts.JsonValues;
import org.recsyscraft.recommender.engine.Deadline;

import java.util.List;
import java.util.Map;

/**
 * Serving boundary independent of protobuf. Missing entities have no field map.
 */
public interface FeatureClient {

    Map<String, Map<String, Object>> fetch(
            String uid, List<String> ids, String version, String trace, Deadline deadline);

    static Map<String, Object> freeze(Map<String, Object> fields) {
        return JsonValues.freezeMap(fields);
    }
}
