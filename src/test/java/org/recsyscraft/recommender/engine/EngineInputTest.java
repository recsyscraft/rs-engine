package org.recsyscraft.recommender.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.Test;
import org.recsyscraft.recommender.contracts.ApiCode;
import org.recsyscraft.recommender.contracts.ApiResponse;
import org.recsyscraft.recommender.contracts.ExperimentAssignment;
import org.recsyscraft.recommender.contracts.ParameterSnapshot;
import org.recsyscraft.recommender.contracts.TrafficResult;

import java.util.List;
import java.util.Map;

class EngineInputTest {

    @Test
    void processorCannotChangeRoutingByMutatingLegacyRequest() {
        Request request = new Request();
        request.set("chain", "selected");
        request.set("count", "3");
        ParameterSnapshot params =
                new ParameterSnapshot(Map.of("count", 3, "enabled", true), Map.of());
        TrafficResult traffic =
                new TrafficResult(
                        "demo",
                        "SUCCESS",
                        "v1",
                        params,
                        List.of(new ExperimentAssignment("domain", "layer", "treatment", 3, false)),
                        "domain",
                        2,
                        false);
        Renderer selected =
                new Renderer() {

                    public String getName() {
                        return "selected";
                    }

                    public ApiResponse render(ExecutionContext context, FinalizedResult result) {
                        assertEquals("selected", context.getChainId());
                        assertEquals("demo", context.getScene());
                        assertEquals(3, context.getParameters().getInt("count", 0));
                        assertTrue(context.getParameters().getBoolean("enabled", false));
                        assertEquals("treatment", context.getAssignments().get(0).getExpName());
                        assertEquals("3", context.getOriginalParameters().get("count"));

                        return new org.recsyscraft.recommender.renderers.JsonRenderer()
                                .render(context, result);
                    }
                };
        Processor processor =
                new Processor() {

                    public String getName() {
                        return "mutate";
                    }

                    public int process(ExecutionContext context, Result result) {
                        assertEquals("3", context.getRequest().get("count"));
                        context.getRequest().set("chain", "other");
                        context.getRequest().set("renderer", "other");
                        context.getRequest().set("count", "999");

                        return callNextProcessor(context, result);
                    }
                };
        ChainPlan chain = TestPlans.plan("selected", List.of(processor), selected);
        ChainFactory chains = mock(ChainFactory.class);
        RenderFactory renderers = mock(RenderFactory.class);
        EngineInput input =
                new EngineInput(
                        request,
                        traffic,
                        "selected",
                        chain,
                        selected,
                        request.getAllParams(),
                        Map.of());
        assertEquals(ApiCode.OK, TestPlans.handler().handle(input).getCode());
        verifyNoInteractions(chains, renderers);
    }

    @Test
    void failedTrafficCannotBecomeAnExecutableInput() {
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new EngineInput(
                                new Request(),
                                TrafficResult.failure("demo", "UNKNOWN_EXPERIMENT"),
                                "default",
                                TestPlans.plan("default", mock(Renderer.class)),
                                mock(Renderer.class),
                                Map.of(),
                                Map.of()));
    }

    @Test
    void executionPlanAndMetadataCannotDisagree() {
        TrafficResult traffic =
                new TrafficResult(
                        "demo",
                        "SUCCESS",
                        "v1",
                        ParameterSnapshot.empty(),
                        List.of(),
                        null,
                        null,
                        false);

        Renderer renderer = mock(Renderer.class);

        ChainPlan plan = TestPlans.plan("selected", renderer);
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new EngineInput(
                                new Request(),
                                traffic,
                                "other",
                                plan,
                                renderer,
                                Map.of(),
                                Map.of()));
        EngineInput input =
                new EngineInput(
                        new Request(), traffic, "selected", plan, renderer, Map.of(), Map.of());
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new ExecutionContext(
                                input, new Execution(TestPlans.plan("other", renderer))));
    }
}
