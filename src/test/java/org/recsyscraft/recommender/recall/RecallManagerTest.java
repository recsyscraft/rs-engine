package org.recsyscraft.recommender.recall;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.recsyscraft.recommender.contracts.ApiCode;
import org.recsyscraft.recommender.contracts.ParamSource;
import org.recsyscraft.recommender.contracts.ParameterSnapshot;
import org.recsyscraft.recommender.contracts.TrafficResult;
import org.recsyscraft.recommender.engine.ChainNode;
import org.recsyscraft.recommender.engine.ChainPlan;
import org.recsyscraft.recommender.engine.EngineInput;
import org.recsyscraft.recommender.engine.Execution;
import org.recsyscraft.recommender.engine.ExecutionContext;
import org.recsyscraft.recommender.engine.Request;
import org.recsyscraft.recommender.engine.RequestMetadata;
import org.recsyscraft.recommender.engine.Result;
import org.recsyscraft.recommender.engine.TestPlans;
import org.recsyscraft.recommender.renderers.JsonRenderer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

class RecallManagerTest {

    interface Action {

        List<RecallItem> run(RecallRequest request) throws Exception;
    }

    RecallSource source(String name, Action action) {
        return new RecallSource() {

            public String getName() {
                return name;
            }

            public List<RecallItem> recall(RecallRequest request) throws Exception {
                return action.run(request);
            }
        };
    }

    RecallSourceRegistry registry(List<RecallSource> sources, List<RecallFilter> filters) {
        return new RecallSourceRegistry(sources, filters, 2, 2, 10, 2, .5, 1000);
    }

    Map<String, Object> config(List<Map<String, Object>> sources, int cap) {
        return Map.of("sources", sources, "max_candidates", cap);
    }

    Map<String, Object> spec(String name, int size, int timeout) {
        return Map.of("name", name, "size", size, "timeout_ms", timeout);
    }

    RecallItem item(String id, double score) {
        return new RecallItem(id, score, Map.of("title", id));
    }

    ExecutionContext context(
            RecallManagerProcessor processor,
            Map<String, Object> config,
            Map<String, Object> params,
            String uid) {
        Map<String, ParamSource> sources = new HashMap<>();
        params.keySet().forEach(key -> sources.put(key, ParamSource.defaults()));

        ChainPlan plan =
                new ChainPlan(
                        "recall",
                        "test",
                        List.of(new ChainNode(processor, config)),
                        new JsonRenderer());
        EngineInput input =
                new EngineInput(
                        new Request(),
                        new TrafficResult(
                                "demo",
                                "SUCCESS",
                                "test",
                                new ParameterSnapshot(params, sources),
                                List.of(),
                                null,
                                null,
                                false),
                        "recall",
                        plan,
                        plan.getRenderer(),
                        Map.of("uid", uid),
                        Map.of(),
                        RequestMetadata.create(System::nanoTime, 5000, "trace-recall"),
                        20,
                        true);

        return new ExecutionContext(input, new Execution(plan));
    }

    @Test
    void sourcesRunInParallelAndMergeInDeclarationOrderWithAllScores() throws Exception {
        CyclicBarrier started = new CyclicBarrier(2);
        RecallSource a =
                source(
                        "a",
                        request -> {
                            started.await(2, TimeUnit.SECONDS);

                            return List.of(item("one", .3), item("shared", .4));
                        });
        RecallSource b =
                source(
                        "b",
                        request -> {
                            started.await(2, TimeUnit.SECONDS);

                            return List.of(item("shared", .8), item("three", .2));
                        });
        RecallSourceRegistry registry = registry(List.of(a, b), List.of());
        try {
            ExecutionContext ctx =
                    context(
                            new RecallManagerProcessor(registry),
                            config(List.of(spec("a", 2, 3000), spec("b", 2, 3000)), 10),
                            Map.of(),
                            "u");
            Result result = new Result();
            assertEquals(0, ctx.getExecution().execute(ctx, result));
            assertEquals(
                    List.of("one", "shared", "three"),
                    result.getDocumentList().stream()
                            .map(org.recsyscraft.recommender.model.Document::getId)
                            .collect(java.util.stream.Collectors.toList()));
            assertEquals(
                    Map.of("a", .4, "b", .8),
                    result.getDocumentList().get(1).getFields().get("recall_scores"));
            assertEquals(
                    List.of("a", "b"),
                    result.getDocumentList().get(1).getFields().get("recall_sources"));
            assertEquals(.8, result.getDocumentList().get(1).getScore());
            assertNull(result.getDegradationReason());
        } finally {
            registry.close();
        }
    }

    @Test
    void filteringQuotasAndGlobalCapPreserveHonestCounts() {
        RecallSource source =
                source(
                        "a",
                        request ->
                                List.of(
                                        item("history", .1),
                                        item("low", .1),
                                        item("one", .5),
                                        item("one", .5),
                                        item("two", .6),
                                        item("three", .7)));
        RecallSourceRegistry registry =
                registry(List.of(source), List.of((request, item) -> item.getScore() >= .5));
        try {
            ExecutionContext ctx =
                    context(
                            new RecallManagerProcessor(registry),
                            config(List.of(spec("a", 2, 1000)), 1),
                            Map.of(),
                            "u");
            ctx.setPullHistory(Set.of("history"));
            Result result = new Result();
            ctx.getExecution().execute(ctx, result);
            assertEquals(2, result.getTotalHits());
            assertEquals(1, result.getHits());
            assertEquals("one", result.getDocumentList().get(0).getId());
        } finally {
            registry.close();
        }
    }

    @Test
    void timeoutsAndFailuresAllowValidDegradationButAllFailedRejects() {
        RecallSource slow =
                source(
                        "slow",
                        request -> {
                            new CountDownLatch(1).await();

                            return List.of(item("late", 1));
                        });
        RecallSource good = source("good", request -> List.of(item("good", .5)));
        RecallSource bad =
                source(
                        "bad",
                        request -> {
                            throw new IllegalStateException("source failure");
                        });
        RecallSourceRegistry registry = registry(List.of(slow, good, bad), List.of());
        try {
            ExecutionContext ctx =
                    context(
                            new RecallManagerProcessor(registry),
                            config(
                                    List.of(
                                            spec("slow", 1, 20),
                                            spec("good", 1, 1000),
                                            spec("bad", 1, 1000)),
                                    10),
                            Map.of(),
                            "u");
            Result result = new Result();
            ctx.getExecution().execute(ctx, result);
            assertEquals("good", result.getDocumentList().get(0).getId());
            assertNotNull(result.getDegradationReason());
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> events =
                    (List<Map<String, Object>>) ctx.getProperty("recall_events");
            assertEquals("TIMEOUT", events.get(0).get("status"));
            assertEquals("FAILED", events.get(2).get("status"));
            ExecutionContext failed =
                    context(
                            new RecallManagerProcessor(registry),
                            config(List.of(spec("bad", 1, 1000)), 10),
                            Map.of(),
                            "u");
            assertThrows(
                    IllegalStateException.class,
                    () -> failed.getExecution().execute(failed, new Result()));
        } finally {
            registry.close();
        }
    }

    @Test
    void successfulEmptySourceAndDisabledSourcesAreNormalEmptyResults() {
        AtomicInteger calls = new AtomicInteger();
        RecallSourceRegistry registry =
                registry(
                        List.of(
                                source(
                                        "empty",
                                        request -> {
                                            calls.incrementAndGet();

                                            return List.of();
                                        })),
                        List.of());
        try {
            Map<String, Object> node =
                    config(
                            List.of(
                                    Map.of(
                                            "name",
                                            "empty",
                                            "size",
                                            3,
                                            "timeout_ms",
                                            1000,
                                            "enabled_parameter",
                                            "enabled",
                                            "size_parameter",
                                            "quota")),
                            10);
            for (Map<String, Object> params :
                    List.of(
                            Map.<String, Object>of(),
                            Map.<String, Object>of("enabled", false),
                            Map.<String, Object>of("quota", 0))) {
                ExecutionContext ctx =
                        context(new RecallManagerProcessor(registry), node, params, "u");
                Result result = new Result();
                ctx.getExecution().execute(ctx, result);
                assertEquals(0, result.getHits());
                assertNull(result.getDegradationReason());
            }

            assertEquals(1, calls.get());
        } finally {
            registry.close();
        }
    }

    @Test
    void brokenConfigurationAndWrongTypedOverridesNeverLaunchWork() {
        AtomicInteger calls = new AtomicInteger();
        RecallSourceRegistry registry =
                registry(
                        List.of(
                                source(
                                        "a",
                                        request -> {
                                            calls.incrementAndGet();

                                            return List.of();
                                        })),
                        List.of());
        try {
            RecallManagerProcessor processor = new RecallManagerProcessor(registry);
            assertThrows(
                    IllegalArgumentException.class,
                    () -> processor.validateConfig(config(List.of(spec("unknown", 1, 1000)), 10)));
            assertThrows(
                    IllegalArgumentException.class,
                    () ->
                            processor.validateConfig(
                                    config(List.of(spec("a", 1, 1000), spec("a", 1, 1000)), 10)));
            ExecutionContext ctx =
                    context(
                            processor,
                            config(
                                    List.of(
                                            Map.of(
                                                    "name",
                                                    "a",
                                                    "size",
                                                    1,
                                                    "timeout_ms",
                                                    1000,
                                                    "size_parameter",
                                                    "quota")),
                                    10),
                            Map.of("quota", "bad"),
                            "u");
            assertThrows(
                    IllegalArgumentException.class,
                    () -> ctx.getExecution().execute(ctx, new Result()));
            assertEquals(0, calls.get());
        } finally {
            registry.close();
        }

        assertThrows(
                IllegalArgumentException.class,
                () ->
                        registry(
                                List.of(
                                        source("same", r -> List.of()),
                                        source("same", r -> List.of())),
                                List.of()));
    }

    @Test
    void concurrentRequestsUseIndependentFrozenWorkerInputsAndTrace() throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2);
        RecallSourceRegistry registry =
                registry(
                        List.of(
                                source(
                                        "a",
                                        request -> {
                                            assertEquals(
                                                    "trace-recall", org.slf4j.MDC.get("trace_id"));
                                            assertThrows(
                                                    UnsupportedOperationException.class,
                                                    () -> request.getInput().put("uid", "changed"));
                                            assertTrue(request.remainingBudgetMillis() > 0);
                                            barrier.await(2, TimeUnit.SECONDS);

                                            return List.of(item(request.getUid(), .5));
                                        })),
                        List.of());
        ExecutorService callers = Executors.newFixedThreadPool(2);
        try {
            RecallManagerProcessor processor = new RecallManagerProcessor(registry);
            List<Future<String>> futures = new ArrayList<>();
            for (String uid : List.of("u1", "u2")) {
                futures.add(
                        callers.submit(
                                () -> {
                                    ExecutionContext ctx =
                                            context(
                                                    processor,
                                                    config(List.of(spec("a", 1, 3000)), 10),
                                                    Map.of(),
                                                    uid);
                                    Result result = new Result();
                                    ctx.getExecution().execute(ctx, result);

                                    return result.getDocumentList().get(0).getId();
                                }));
            }

            assertEquals("u1", futures.get(0).get(4, TimeUnit.SECONDS));
            assertEquals("u2", futures.get(1).get(4, TimeUnit.SECONDS));
        } finally {
            callers.shutdownNow();
            registry.close();
        }
    }

    @Test
    void circuitUsesRollingFailuresAndAllowsOnlyOneRecoveryProbe() {
        RecallSourceRegistry.Circuit circuit = new RecallSourceRegistry.Circuit(4, 2, .5, 100);
        assertEquals(false, circuit.acquire(0));
        circuit.record(false, 0, false);
        circuit.record(true, 1, false);
        assertNull(circuit.acquire(50));
        assertEquals(true, circuit.acquire(101));
        assertNull(circuit.acquire(102));
        // old in-flight completion cannot heal the circuit
        circuit.record(true, 102, false);
        // old in-flight completion cannot heal the circuit
        assertNull(circuit.acquire(103));
        circuit.record(true, 103, true);
        assertEquals(false, circuit.acquire(104));
    }

    @Test
    void interruptedCallerReleasesRecoveryProbeAndPreservesInterrupt() {
        RecallSourceRegistry registry =
                registry(
                        List.of(
                                source(
                                        "a",
                                        request -> {
                                            new CountDownLatch(1).await();

                                            return List.of();
                                        })),
                        List.of());
        try {
            RecallSourceRegistry.Circuit circuit = registry.get("a").circuit;
            long earlier = System.nanoTime() - TimeUnit.SECONDS.toNanos(2);
            circuit.record(false, earlier, false);
            circuit.record(false, earlier, false);
            ExecutionContext ctx =
                    context(
                            new RecallManagerProcessor(registry),
                            config(List.of(spec("a", 1, 1000)), 10),
                            Map.of(),
                            "u");
            Thread.currentThread().interrupt();
            assertThrows(
                    IllegalStateException.class,
                    () -> ctx.getExecution().execute(ctx, new Result()));
            assertTrue(Thread.currentThread().isInterrupted());
            assertEquals(true, circuit.acquire(System.nanoTime() + TimeUnit.SECONDS.toNanos(2)));
        } finally {
            Thread.interrupted();
            registry.close();
        }
    }

    @Test
    void exhaustedGlobalBudgetWithNoValidRecallReturns504() {
        java.util.concurrent.atomic.AtomicLong clock = new java.util.concurrent.atomic.AtomicLong();
        RecallSourceRegistry registry =
                registry(
                        List.of(
                                source(
                                        "a",
                                        request -> {
                                            clock.set(20_000_000);

                                            return List.of(item("late", 1));
                                        })),
                        List.of());
        try {
            RecallManagerProcessor manager = new RecallManagerProcessor(registry);

            ChainPlan plan =
                    new ChainPlan(
                            "recall",
                            "test",
                            List.of(
                                    new ChainNode(
                                            manager, config(List.of(spec("a", 1, 1000)), 10))),
                            new JsonRenderer());
            EngineInput input =
                    new EngineInput(
                            new Request(),
                            new TrafficResult(
                                    "demo",
                                    "SUCCESS",
                                    "test",
                                    ParameterSnapshot.empty(),
                                    List.of(),
                                    null,
                                    null,
                                    false),
                            "recall",
                            plan,
                            plan.getRenderer(),
                            Map.of(),
                            Map.of(),
                            RequestMetadata.create(clock::get, 10, "budget"),
                            20,
                            true);
            assertEquals(ApiCode.DEADLINE_EXCEEDED, TestPlans.handler().handle(input).getCode());
        } finally {
            registry.close();
        }
    }

    @Test
    void saturatedSourcePoolIsRejectedWithoutBlockingOtherSource() throws Exception {
        RecallSourceRegistry registry =
                new RecallSourceRegistry(
                        List.of(
                                source("busy", request -> List.of()),
                                source("good", request -> List.of(item("good", 1)))),
                        List.of(),
                        1,
                        1,
                        10,
                        2,
                        .5,
                        1000);
        CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);
        try {
            registry.get("busy")
                    .pool
                    .submit(
                            () -> {
                                started.countDown();
                                try {
                                    release.await();
                                } catch (InterruptedException error) {
                                    Thread.currentThread().interrupt();
                                }
                            });
            assertTrue(started.await(2, TimeUnit.SECONDS));
            registry.get("busy").pool.submit(() -> {});
            ExecutionContext ctx =
                    context(
                            new RecallManagerProcessor(registry),
                            config(List.of(spec("busy", 1, 1000), spec("good", 1, 1000)), 10),
                            Map.of(),
                            "u");
            Result result = new Result();
            ctx.getExecution().execute(ctx, result);
            assertEquals("good", result.getDocumentList().get(0).getId());
            assertNotNull(result.getDegradationReason());
        } finally {
            release.countDown();
            registry.close();
        }
    }
}
