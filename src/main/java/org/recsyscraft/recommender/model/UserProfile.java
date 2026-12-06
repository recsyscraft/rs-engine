package org.recsyscraft.recommender.model;

import java.util.HashMap;
import java.util.Map;

/**
 * User profile.
 */
public class UserProfile {

    private boolean newUser;
    private final Map<String, Double> categoryWeights = new HashMap<>();

    public boolean isNewUser() {
        return newUser;
    }

    public void setNewUser(boolean newUser) {
        this.newUser = newUser;
    }

    public Map<String, Double> getCategoryWeights() {
        return categoryWeights;
    }
}
