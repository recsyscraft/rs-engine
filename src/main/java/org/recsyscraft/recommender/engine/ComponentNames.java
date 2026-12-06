package org.recsyscraft.recommender.engine;

/**
 * Shared validation for configuration IDs and extension registration names.
 */
final class ComponentNames {

    private ComponentNames() {
    }

    static String requireValid(String name) {
        if (name == null
                || name.length() > 128
                || name.contains("..")
                || !name.matches("[A-Za-z0-9_][A-Za-z0-9_.-]*")) {
            throw new IllegalArgumentException("Invalid component name: " + name);
        }

        return name;
    }
}
