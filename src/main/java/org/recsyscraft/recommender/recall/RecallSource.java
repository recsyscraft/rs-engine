package org.recsyscraft.recommender.recall;

import java.util.List;

/** Implementations are shared, thread safe, and should apply the supplied client timeout. */
public interface RecallSource {

    String getName();

    List<RecallItem> recall(RecallRequest request) throws Exception;
}
