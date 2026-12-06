package org.recsyscraft.recommender.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.recsyscraft.recommender.contracts.ParameterSnapshot;
import org.recsyscraft.recommender.contracts.TrafficResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

class WorkflowTest {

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

    private ExecutionContext context(ChainPlan plan) {
        return new ExecutionContext(new Request(), new Execution(plan));
    }

    private EngineInput input(ChainPlan plan, Renderer selected) {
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
                selected,
                Map.of(),
                Map.of());
    }

    @Test
    void declaredOrderAndParentInvocationAreRestoredOnUnwind() {
        List<String> events = new ArrayList<>();
        Processor first =
                processor(
                        "first",
                        (ctx, result) -> {
                            events.add(ctx.getNodeInvocation().getName() + ":before");
                            int code = ctx.getExecution().executeNext(ctx, result);
                            assertEquals(0, ctx.getNodeInvocation().getIndex());
                            events.add(ctx.getNodeInvocation().getName() + ":after");

                            return code;
                        });
        Processor second =
                processor(
                        "second",
                        (ctx, result) -> {
                            events.add("second");

                            return 0;
                        });
        ExecutionContext ctx = context(TestPlans.plan(List.of(first, second)));
        assertEquals(0, ctx.getExecution().execute(ctx, new Result()));
        assertEquals(List.of("first:before", "second", "first:after"), events);
        assertEquals(Set.of("test:0", "test:1"), ctx.getProcessTimer().keySet());
        assertThrows(IllegalStateException.class, ctx::getNodeInvocation);
    }

    @Test
    void processorCanShortCircuitWithoutCallingDownstream() {
        Processor first = processor("stop", (ctx, result) -> 0);
        Processor next =
                processor(
                        "next",
                        (ctx, result) -> {
                            fail("Must not run downstream");

                            return 0;
                        });
        ExecutionContext ctx = context(TestPlans.plan(List.of(first, next)));
        assertEquals(0, ctx.getExecution().execute(ctx, new Result()));
        assertEquals(Set.of("test:0"), ctx.getProcessTimer().keySet());
    }

    @Test
    void errorsAndExceptionsPropagateAndAlwaysRestoreFrameAndRecordTime() {
        Processor wrap =
                processor("wrap", (ctx, result) -> ctx.getExecution().executeNext(ctx, result));
        ExecutionContext failure =
                context(TestPlans.plan(List.of(wrap, processor("fail", (ctx, result) -> -7))));
        assertEquals(-7, failure.getExecution().execute(failure, new Result()));
        ExecutionContext throwing =
                context(
                        TestPlans.plan(
                                List.of(
                                        wrap,
                                        processor(
                                                "throw",
                                                (ctx, result) -> {
                                                    throw new IllegalStateException("failure");
                                                }))));
        assertThrows(
                IllegalStateException.class,
                () -> throwing.getExecution().execute(throwing, new Result()));
        assertEquals(Set.of("test:0", "test:1"), throwing.getProcessTimer().keySet());
        assertThrows(IllegalStateException.class, throwing::getNodeInvocation);
    }

    @Test
    void failedProcessorResultsRenderOnlyAnErrorAfterFinalization() {

        Renderer renderer = mock(Renderer.class);
        when(renderer.render(any(), any()))
                .thenAnswer(
                        call -> {
                            FinalizedResult result = call.getArgument(1);
                            assertEquals(
                                    ExecutionOutcome.Status.FAILED,
                                    result.getOutcome().getStatus());
                            assertTrue(result.getItems().isEmpty());

                            return new org.recsyscraft.recommender.renderers.JsonRenderer()
                                    .render(call.getArgument(0), result);
                        });

        ChainPlan plan =
                TestPlans.plan(
                        "failure", List.of(processor("fail", (ctx, result) -> -17)), renderer);
        assertEquals(
                org.recsyscraft.recommender.contracts.ApiCode.EXECUTION_FAILED,
                TestPlans.handler().handle(input(plan, renderer)).getCode());
        verify(renderer).render(any(), any());
    }

    @Test
    void applicationSelectedRendererWinsAndItsExceptionIsClassified() {
        Renderer fallback = mock(Renderer.class), selected = mock(Renderer.class);
        when(selected.render(any(), any())).thenThrow(new IllegalStateException("private failure"));

        ChainPlan plan = TestPlans.plan("test", fallback);
        assertEquals(
                org.recsyscraft.recommender.contracts.ApiCode.RENDER_FAILED,
                TestPlans.handler().handle(input(plan, selected)).getCode());
        verifyNoInteractions(fallback);
    }

    @Test
    void nextCannotRunOutsideInvocationOrWithAnotherExecutor() {

        ChainPlan plan = TestPlans.plan("test", mock(Renderer.class));
        ExecutionContext ctx = context(plan);
        assertThrows(
                IllegalStateException.class,
                () -> ctx.getExecution().executeNext(ctx, new Result()));
        assertThrows(
                IllegalArgumentException.class,
                () -> new Execution(plan).execute(ctx, new Result()));
    }
}
