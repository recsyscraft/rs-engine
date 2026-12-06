package org.recsyscraft.recommender.engine;

@FunctionalInterface
public interface NanoClock {

    long nanoTime();
}
