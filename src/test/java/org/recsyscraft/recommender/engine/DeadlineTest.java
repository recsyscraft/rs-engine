package org.recsyscraft.recommender.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

import org.junit.jupiter.api.Test;
import org.recsyscraft.recommender.contracts.ApiCode;
import org.recsyscraft.recommender.contracts.ApiResponse;
import org.recsyscraft.recommender.contracts.ExecutionEvent;
import org.recsyscraft.recommender.contracts.ParameterSnapshot;
import org.recsyscraft.recommender.contracts.TrafficResult;
import org.recsyscraft.recommender.model.Document;
import org.recsyscraft.recommender.renderers.JsonRenderer;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

class DeadlineTest {

    private Processor processor(
            String name, java.util.function.ToIntBiFunction<ExecutionContext, Result> action) {
        return new Processor() {

            public String getName() {
                return name;
            }

            public int process(ExecutionContext ctx, Result result) {
                return action.applyAsInt(ctx, result);
            }
        };
    }

    private EngineInput input(ChainPlan plan, AtomicLong clock, int budget) {
        return new EngineInput(
                new Request(),
                new TrafficResult(
                        "demo",
                        "SUCCESS",
                        "v1",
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
                RequestMetadata.create(clock::get, budget, "deadline-test"),
                20,
                true);
    }

    @Test
    void childBudgetCannotExceedParentAndMillisRoundDown() {
        AtomicLong clock = new AtomicLong();
        Deadline parent = Deadline.afterMillis(clock::get, 10), child = parent.child(100);
        clock.set(9_500_000);
        assertEquals(500_000, child.remainingNanos());
        assertEquals(0, child.remainingMillis());
        child.check();
        clock.set(10_000_000);
        assertThrows(BudgetExceededException.class, child::check);
        assertThrows(IllegalArgumentException.class, () -> Deadline.afterMillis(clock::get, 0));
    }

    @Test
    void nodeBudgetExpiresCooperativelyAndRestoresParentFrame() {
        AtomicLong clock = new AtomicLong();
        Processor work =
                processor(
                        "work",
                        (ctx, result) -> {
                            assertEquals(2, ctx.remainingBudgetMillis());
                            clock.set(3_000_000);

                            return 0;
                        });

        ChainPlan plan =
                new ChainPlan(
                        "node",
                        "v1",
                        List.of(new ChainNode(work, Map.of("timeout_ms", 2))),
                        new JsonRenderer());
        ExecutionContext ctx = new ExecutionContext(input(plan, clock, 100), new Execution(plan));
        assertThrows(
                BudgetExceededException.class, () -> ctx.getExecution().execute(ctx, new Result()));
        assertEquals(97, ctx.remainingBudgetMillis());
        assertThrows(IllegalStateException.class, ctx::getNodeInvocation);
        assertEquals("DEADLINE_EXCEEDED", ctx.getExecutionEvents().get(0).getStatus());
    }

    @Test
    void inclusiveAndSelfTimingsDoNotDoubleCountNestedExecution() {
        AtomicLong clock = new AtomicLong();
        Processor parent =
                processor(
                        "parent",
                        (ctx, result) -> {
                            clock.addAndGet(3_000_000);
                            int code = ctx.getExecution().executeNext(ctx, result);
                            clock.addAndGet(2_000_000);

                            return code;
                        });
        Processor child =
                processor(
                        "child",
                        (ctx, result) -> {
                            clock.addAndGet(4_000_000);

                            return 0;
                        });

        ChainPlan plan = TestPlans.plan("timing", List.of(parent, child), new JsonRenderer());
        ApiResponse response = TestPlans.handler().handle(input(plan, clock, 100));
        @SuppressWarnings("unchecked")
        List<ExecutionEvent> events =
                (List<ExecutionEvent>) response.getDebug().get("execution_events");
        assertEquals(4.0, events.get(0).getSelfMs());
        assertEquals(9.0, events.get(1).getInclusiveMs());
        assertEquals(5.0, events.get(1).getSelfMs());
        assertEquals(9.0, response.getDebug().get("process_ms"));
    }

    @Test
    void expiredGlobalBudgetNeverStartsProcessorAndDeclaredValidFallbackCanSurviveExpiry() {
        AtomicLong clock = new AtomicLong();
        Processor never =
                processor(
                        "never",
                        (ctx, result) -> {
                            fail("Must not execute");

                            return 0;
                        });

        ChainPlan plan = TestPlans.plan("never", List.of(never), new JsonRenderer());
        EngineInput input = input(plan, clock, 1);
        clock.set(2_000_000);
        assertEquals(ApiCode.DEADLINE_EXCEEDED, TestPlans.handler().handle(input).getCode());
        Processor fallback =
                processor(
                        "fallback",
                        (ctx, result) -> {
                            result.appendDoc(new Document("fallback"));
                            result.markDegraded("budget fallback");
                            clock.addAndGet(2_000_000);

                            return 0;
                        });
        ChainPlan fallbackPlan = TestPlans.plan("fallback", List.of(fallback), new JsonRenderer());
        ApiResponse response = TestPlans.handler().handle(input(fallbackPlan, clock, 1));
        assertEquals(ApiCode.OK, response.getCode());
        assertEquals(ExecutionOutcome.Status.DEGRADED, response.getMeta().get("status"));
    }

    @Test
    void nonzeroProcessorFailureCannotBecomeDegradationWhenBudgetAlsoExpires() {
        AtomicLong clock = new AtomicLong();
        Processor failure =
                processor(
                        "failure",
                        (ctx, result) -> {
                            result.markDegraded("should not override failure");
                            clock.addAndGet(2_000_000);

                            return -7;
                        });

        ChainPlan plan = TestPlans.plan("failure", List.of(failure), new JsonRenderer());
        assertEquals(
                ApiCode.EXECUTION_FAILED,
                TestPlans.handler().handle(input(plan, clock, 1)).getCode());
    }
}
