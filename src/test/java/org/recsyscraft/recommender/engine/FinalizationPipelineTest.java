package org.recsyscraft.recommender.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;
import org.recsyscraft.recommender.contracts.ApiCode;
import org.recsyscraft.recommender.contracts.ApiResponse;
import org.recsyscraft.recommender.contracts.ParameterSnapshot;
import org.recsyscraft.recommender.contracts.RecommendedItem;
import org.recsyscraft.recommender.contracts.TrafficResult;
import org.recsyscraft.recommender.model.Document;
import org.recsyscraft.recommender.renderers.JsonRenderer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

class FinalizationPipelineTest {

    private Processor processor(
            String name, java.util.function.ToIntBiFunction<ExecutionContext, Result> action) {
        return new Processor() {

            public String getName() {
                return name;
            }

            public int process(ExecutionContext context, Result result) {
                return action.applyAsInt(context, result);
            }
        };
    }

    private EngineInput input(
            ChainPlan plan, NanoClock clock, int budget, int limit, boolean debug) {
        return new EngineInput(
                new Request(),
                new TrafficResult(
                        "demo",
                        "SUCCESS",
                        "traffic-v1",
                        ParameterSnapshot.empty(),
                        List.of(),
                        null,
                        null,
                        false),
                plan.getName(),
                plan,
                plan.getRenderer(),
                Map.of(),
                Map.of(),
                RequestMetadata.create(clock, budget, "pipeline-trace"),
                limit,
                debug);
    }

    private Document doc(String id) {
        Document doc = new Document(id);
        doc.setScore(.5);

        return doc;
    }

    @Test
    void successShortCircuitExceptionAndExpiredBudgetAllFinalizeExactlyOnce() {
        for (String mode : List.of("success", "short", "exception", "budget", "error")) {
            AtomicLong clock = new AtomicLong();
            ResponseFinalizer finalizer =
                    spy(new ResponseFinalizer(new DefaultOutputValidator(), "title"));
            DeliveryLogger delivery = mock(DeliveryLogger.class);
            Processor first =
                    processor(
                            "first",
                            (ctx, result) -> {
                                result.appendDoc(doc("partial"));
                                switch (mode) {
                                    case "exception":
                                        throw new IllegalStateException("secret error");
                                    case "budget":
                                        clock.addAndGet(2_000_000);

                                        return 0;
                                    case "error":
                                        return -1;
                                    case "short":
                                        return 0;
                                    default:
                                        return ctx.getExecution().executeNext(ctx, result);
                                }
                            });
            Processor second =
                    processor(
                            "second",
                            (ctx, result) -> {
                                result.appendDoc(doc("second"));

                                return 0;
                            });

            ChainPlan plan = TestPlans.plan("pipeline", List.of(first, second), new JsonRenderer());
            ApiResponse response =
                    new ChainHandler(finalizer, delivery)
                            .handle(input(plan, clock::get, 1, 20, true));
            verify(finalizer).finalizeResult(any(), any(), any());
            verify(delivery)
                    .record(
                            any(),
                            argThat(result -> result.getOutcome().getCode() == response.getCode()));
            if (mode.equals("success") || mode.equals("short")) {
                assertEquals(ApiCode.OK, response.getCode());
            } else {
                assertEquals(
                        mode.equals("budget")
                                ? ApiCode.DEADLINE_EXCEEDED
                                : ApiCode.EXECUTION_FAILED,
                        response.getCode());
                assertNull(response.getData());
                assertNotNull(response.getTraceId());
                assertFalse(response.getMessage().contains("secret"));
            }
        }
    }

    @Test
    void finalizedItemsKeepOrderLimitAndDeepCopiesWithoutChangingCandidates() {
        AtomicLong clock = new AtomicLong();
        List<String> genres = new ArrayList<>(List.of("original"));
        Document first = doc("first");
        first.setField("genres", genres);
        first.setField("private_feature", "secret");
        Document second = doc("second"), third = doc("third");
        Result candidates = new Result();
        candidates.setDocList(List.of(first, second, third));

        ChainPlan plan = TestPlans.plan("snapshot", new JsonRenderer());
        ExecutionContext ctx =
                new ExecutionContext(input(plan, clock::get, 100, 2, false), new Execution(plan));
        FinalizedResult result =
                new ResponseFinalizer(new DefaultOutputValidator(), "genres")
                        .finalizeResult(ctx, ExecutionOutcome.success(), candidates);
        assertEquals(
                List.of("first", "second"),
                result.getItems().stream()
                        .map(RecommendedItem::getId)
                        .collect(java.util.stream.Collectors.toList()));
        assertEquals(3, candidates.getHits());
        genres.clear();
        first.setScore(99);
        candidates.reset();
        assertEquals(.5, result.getItems().get(0).getScore());
        assertEquals(List.of("original"), result.getItems().get(0).getFields().get("genres"));
        assertFalse(result.getItems().get(0).getFields().containsKey("private_feature"));
        assertThrows(UnsupportedOperationException.class, () -> result.getItems().clear());
        assertThrows(
                UnsupportedOperationException.class,
                () -> result.getItems().get(0).getFields().clear());
    }

    @Test
    void invalidDuplicateNonFiniteReservedAndCyclicCandidatesCannotEscape() {

        ChainPlan plan = TestPlans.plan("validate", new JsonRenderer());
        ExecutionContext ctx =
                new ExecutionContext(
                        input(plan, System::nanoTime, 1000, 20, false), new Execution(plan));
        ResponseFinalizer finalizer = new ResponseFinalizer(new DefaultOutputValidator(), "title");
        Document invalidScore = doc("score");
        invalidScore.setScore(Double.NaN);
        Document reserved = doc("reserved");
        reserved.setField("id", "spoofed");
        Document invalidObject = doc("object");
        invalidObject.setField("value", new Object());
        Document cycle = doc("cycle");
        Map<String, Object> cyclic = new HashMap<>();
        cyclic.put("self", cyclic);
        cycle.setField("value", cyclic);
        for (List<Document> documents :
                List.of(
                        List.of(doc("same"), doc("same")),
                        List.of(invalidScore),
                        List.of(reserved),
                        List.of(invalidObject),
                        List.of(cycle))) {
            Result result = new Result();
            result.setDocList(documents);

            FinalizedResult finalized =
                    finalizer.finalizeResult(ctx, ExecutionOutcome.success(), result);
            assertEquals(ExecutionOutcome.Status.FAILED, finalized.getOutcome().getStatus());
            assertTrue(finalized.getItems().isEmpty());
        }
    }

    @Test
    void explicitDegradationIsAllowedAndImplicitPartialFailureIsNot() {
        Processor fallback =
                processor(
                        "fallback",
                        (ctx, result) -> {
                            result.appendDoc(doc("fallback"));
                            result.markDegraded("local fallback");

                            return 0;
                        });

        ChainPlan plan = TestPlans.plan("fallback", List.of(fallback), new JsonRenderer());
        ApiResponse response =
                TestPlans.handler().handle(input(plan, System::nanoTime, 1000, 20, false));
        assertEquals(ApiCode.OK, response.getCode());
        assertEquals(ExecutionOutcome.Status.DEGRADED, response.getMeta().get("status"));
        assertEquals("local fallback", response.getMeta().get("degradation_reason"));
    }

    @Test
    void rendererCannotReorderFinalizedItemsAndFailureLogsNoDeliveryItems() {

        Renderer renderer =
                new Renderer() {

                    public String getName() {
                        return "reorder";
                    }

                    public ApiResponse render(ExecutionContext ctx, FinalizedResult result) {
                        List<RecommendedItem> changed = new ArrayList<>(result.getItems());
                        Collections.reverse(changed);

                        return ApiResponse.success(changed, Map.of(), null);
                    }
                };
        Processor produce =
                processor(
                        "produce",
                        (ctx, result) -> {
                            result.appendDoc(doc("one"));
                            result.appendDoc(doc("two"));

                            return 0;
                        });

        ChainPlan plan = TestPlans.plan("reorder", List.of(produce), renderer);
        DeliveryLogger delivery = mock(DeliveryLogger.class);
        ApiResponse response =
                new ChainHandler(
                                new ResponseFinalizer(new DefaultOutputValidator(), "title"),
                                delivery)
                        .handle(input(plan, System::nanoTime, 1000, 20, false));
        assertEquals(ApiCode.RENDER_FAILED, response.getCode());
        assertNull(response.getData());
        verify(delivery)
                .record(
                        any(),
                        argThat(
                                result ->
                                        result.getItems().isEmpty()
                                                && result.getOutcome().getCode()
                                                        == ApiCode.RENDER_FAILED));
    }

    @Test
    void budgetExhaustedDuringFinalizationOrRenderingCannotPublishSuccessfulCandidates() {
        for (String stage : List.of("finalize", "render")) {
            AtomicLong clock = new AtomicLong();
            Processor produce =
                    processor(
                            "produce",
                            (ctx, result) -> {
                                result.appendDoc(doc("one"));

                                return 0;
                            });

            Renderer renderer =
                    new Renderer() {

                        public String getName() {
                            return "timed";
                        }

                        public ApiResponse render(ExecutionContext ctx, FinalizedResult result) {
                            if (stage.equals("render")) {
                                clock.addAndGet(2_000_000);
                            }

                            return new JsonRenderer().render(ctx, result);
                        }
                    };

            ChainPlan plan = TestPlans.plan("cleanup", List.of(produce), renderer);
            OutputValidator validator =
                    result -> {
                        new DefaultOutputValidator().validate(result);
                        if (stage.equals("finalize")) {
                            clock.addAndGet(2_000_000);
                        }
                    };
            DeliveryLogger delivery = mock(DeliveryLogger.class);
            ApiResponse response =
                    new ChainHandler(new ResponseFinalizer(validator, "title"), delivery)
                            .handle(input(plan, clock::get, 1, 20, false));
            assertEquals(ApiCode.DEADLINE_EXCEEDED, response.getCode());
            assertNull(response.getData());
            verify(delivery).record(any(), argThat(result -> result.getItems().isEmpty()));
        }
    }
}
