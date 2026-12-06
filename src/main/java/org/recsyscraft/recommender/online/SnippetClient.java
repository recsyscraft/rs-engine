package org.recsyscraft.recommender.online;

import org.recsyscraft.recommender.engine.Deadline;

import java.util.List;
import java.util.Map;

/**
 * Serving boundary for display snippets: movie_id -> final response fields.
 *
 * <p>Kept separate from {@link FeatureClient} on purpose. Ranking features and the display payload
 * change for different reasons, so the snippet can gain fields without touching the chain or the
 * feature contract. Missing entities are simply absent from the returned map.
 */
public interface SnippetClient {

    Map<String, Map<String, Object>> fetch(List<String> ids, String trace, Deadline deadline);
}
