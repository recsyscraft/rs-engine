package org.recsyscraft.recommender.recall;

/** Optional lightweight business filtering, called on the request thread after merge. */
public interface RecallFilter {

    boolean accepts(RecallRequest request, RecallItem item);
}
