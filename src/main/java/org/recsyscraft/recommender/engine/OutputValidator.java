package org.recsyscraft.recommender.engine;

/** Replaceable shape/business validation hook; this is not a content safety service. */
public interface OutputValidator {

    void validate(Result result);
}
