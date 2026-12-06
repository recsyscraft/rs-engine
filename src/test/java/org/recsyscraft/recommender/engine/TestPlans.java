package org.recsyscraft.recommender.engine;

import org.recsyscraft.recommender.processors.DefaultProcessor;
import org.recsyscraft.recommender.renderers.JsonRenderer;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Test fixtures still construct the same immutable plans used by production. */
public final class TestPlans {

    private TestPlans() {}

    public static ChainHandler handler() {
        return new ChainHandler(
                new ResponseFinalizer(new DefaultOutputValidator(), "title,genres,year"),
                (context, result) -> {});
    }

    public static ChainPlan plan(String name, List<Processor> processors, Renderer renderer) {
        return new ChainPlan(
                name,
                "test-version",
                processors.stream()
                        .map(p -> new ChainNode(p, Map.of()))
                        .collect(Collectors.toList()),
                renderer);
    }

    public static ChainPlan plan(String name, Renderer renderer) {
        return plan(name, List.of(new DefaultProcessor()), renderer);
    }

    public static ChainPlan plan(List<Processor> processors) {
        return plan("test", processors, new JsonRenderer());
    }
}
