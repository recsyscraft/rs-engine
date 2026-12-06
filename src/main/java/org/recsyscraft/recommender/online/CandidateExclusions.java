package org.recsyscraft.recommender.online;

import java.util.Set;

/** Business-specific item exclusions computed before recall. */
public interface CandidateExclusions {

    Set<String> excludedItems(String uid);
}
