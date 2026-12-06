package org.recsyscraft.recommender.online;

import org.recsyscraft.recommender.engine.Deadline;

import java.util.List;
import java.util.Map;

/**
 * A resolved model contract is pinned for the lifetime of a request.
 */
public interface PredictionClient {

    final class Contract {

        public final String name, version;

        public final List<String> features;

        public final int maxBatch;

        public Contract(String name, String version, List<String> features, int maxBatch) {
            this.name = name;
            this.version = version;
            this.features = List.copyOf(features);
            this.maxBatch = maxBatch;
            if (name.isBlank() || version.isBlank() || maxBatch < 1) {
                throw new IllegalArgumentException("Invalid model metadata");
            }
        }
    }

    Contract contract();

    Map<String, Double> predict(
            String uid, String requestId, Map<String, List<Float>> rows, Deadline deadline);
}
