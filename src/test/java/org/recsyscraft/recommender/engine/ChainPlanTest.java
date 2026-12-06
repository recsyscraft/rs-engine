package org.recsyscraft.recommender.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.recsyscraft.recommender.renderers.JsonRenderer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

class ChainPlanTest {

    private Processor configurable(
            java.util.function.ToIntBiFunction<ExecutionContext, Result> action) {
        return new Processor() {

            public String getName() {
                return "configured";
            }

            public void validateConfig(Map<String, Object> config) {}

            public int process(ExecutionContext ctx, Result result) {
                return action.applyAsInt(ctx, result);
            }
        };
    }

    @SuppressWarnings("unchecked")
    @Test
    void planDeepCopiesMutableInputAndRejectsAllPublishedMutations() {
        Map<String, Object> nested = new HashMap<>(Map.of("value", "original"));
        List<Object> items = new ArrayList<>(List.of(nested));
        Map<String, Object> input = new HashMap<>(Map.of("items", items));
        Processor processor = configurable((ctx, result) -> 0);
        ChainNode node = new ChainNode(processor, input);

        List<ChainNode> nodes = new ArrayList<>(List.of(node));

        ChainPlan plan = new ChainPlan("immutable", "v1", nodes, new JsonRenderer());
        nested.put("value", "changed");
        items.clear();
        input.clear();
        nodes.clear();
        List<Object> frozenItems = (List<Object>) node.getConfig().get("items");
        Map<String, Object> frozenNested = (Map<String, Object>) frozenItems.get(0);
        assertEquals("original", frozenNested.get("value"));
        assertThrows(UnsupportedOperationException.class, () -> plan.getNodes().clear());
        assertThrows(UnsupportedOperationException.class, () -> node.getConfig().clear());
        assertThrows(UnsupportedOperationException.class, frozenItems::clear);
        assertThrows(UnsupportedOperationException.class, frozenNested::clear);
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new ChainNode(
                                processor,
                                Map.of(
                                        "mutable",
                                        new java.util.concurrent.atomic.AtomicInteger(1))));
        assertThrows(
                IllegalArgumentException.class,
                () -> new ChainNode(processor, Map.of("number", Double.NaN)));
        assertThrows(
                IllegalArgumentException.class,
                () -> new ChainPlan("duplicate", "v1", List.of(node, node), new JsonRenderer()));
    }

    @Test
    void oneSingletonUsesDifferentConfigsConcurrentlyWithoutCrossRequestState() throws Exception {
        CountDownLatch entered = new CountDownLatch(2);
        Processor shared =
                configurable(
                        (ctx, result) -> {
                            String expected = ctx.getRequest().get("expected");
                            Map<String, Object> config = ctx.getNodeConfig();
                            entered.countDown();
                            try {
                                assertTrue(entered.await(5, TimeUnit.SECONDS));
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                throw new IllegalStateException(e);
                            }

                            assertEquals(expected, config.get("label"));
                            assertSame(config, ctx.getNodeConfig());
                            ctx.setStringProperty("seen", expected);

                            return 0;
                        });
        ChainPlan first =
                new ChainPlan(
                        "first",
                        "v1",
                        List.of(new ChainNode(shared, Map.of("label", "A"))),
                        new JsonRenderer());
        ChainPlan second =
                new ChainPlan(
                        "second",
                        "v1",
                        List.of(new ChainNode(shared, Map.of("label", "B"))),
                        new JsonRenderer());
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<String> a = pool.submit(() -> execute(first, "A"));
            Future<String> b = pool.submit(() -> execute(second, "B"));
            assertEquals("A", a.get(10, TimeUnit.SECONDS));
            assertEquals("B", b.get(10, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    private String execute(ChainPlan plan, String expected) {
        Request request = new Request();
        request.set("expected", expected);
        Execution execution = new Execution(plan);
        ExecutionContext context = new ExecutionContext(request, execution);
        assertEquals(0, execution.execute(context, new Result()));
        assertThrows(IllegalStateException.class, context::getNodeConfig);
        assertEquals(java.util.Set.of(plan.getName() + ":0"), context.getProcessTimer().keySet());

        return context.getStringProperty("seen");
    }

    @Test
    void downstreamConfigurationCannotReplaceParentConfigurationOnReturn() {
        Processor parent =
                configurable(
                        (ctx, result) -> {
                            assertEquals("parent", ctx.getNodeConfig().get("label"));
                            int code = ctx.getExecution().executeNext(ctx, result);
                            assertEquals("parent", ctx.getNodeConfig().get("label"));

                            return code;
                        });
        Processor child =
                new Processor() {

                    public String getName() {
                        return "child";
                    }

                    public void validateConfig(Map<String, Object> config) {}

                    public int process(ExecutionContext ctx, Result result) {
                        assertEquals("child", ctx.getNodeConfig().get("label"));

                        return callNextProcessor(ctx, result);
                    }
                };

        ChainPlan plan =
                new ChainPlan(
                        "wrap",
                        "v1",
                        List.of(
                                new ChainNode(parent, Map.of("label", "parent")),
                                new ChainNode(child, Map.of("label", "child"))),
                        new JsonRenderer());
        Execution execution = new Execution(plan);
        assertEquals(
                0, execution.execute(new ExecutionContext(new Request(), execution), new Result()));
    }
}
