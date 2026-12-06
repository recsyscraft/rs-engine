package org.recsyscraft.recommender.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.argThat;
import static org.mockito.Mockito.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.recsyscraft.recommender.contracts.ApiCode;
import org.recsyscraft.recommender.contracts.ApiResponse;
import org.recsyscraft.recommender.contracts.ParameterSnapshot;
import org.recsyscraft.recommender.contracts.TrafficResult;
import org.recsyscraft.recommender.engine.ChainFactory;
import org.recsyscraft.recommender.engine.ChainHandler;
import org.recsyscraft.recommender.engine.EngineInput;
import org.recsyscraft.recommender.engine.RenderFactory;
import org.recsyscraft.recommender.engine.Renderer;
import org.recsyscraft.recommender.engine.Request;
import org.recsyscraft.recommender.engine.TestPlans;
import org.recsyscraft.recommender.experiments.framework.MultiLayerExpFramework;
import org.recsyscraft.recommender.renderers.JsonRenderer;
import org.recsyscraft.recommender.traffic.SceneRegistry;
import org.recsyscraft.recommender.traffic.TrafficSplitter;

import java.util.List;
import java.util.Map;

class RecommendationServiceTest {

    private final SceneRegistry scenes = new SceneRegistry();

    private final TrafficSplitter splitter =
            new TrafficSplitter(new MultiLayerExpFramework(), scenes);

    private final ChainFactory chains = mock(ChainFactory.class);
    private final RenderFactory renderers = mock(RenderFactory.class);
    private final ChainHandler handler = mock(ChainHandler.class);

    private RecommendationService service(boolean debug) {
        scenes.load("classpath:");

        return new RecommendationService(splitter, chains, renderers, handler, debug);
    }

    @Test
    void serverDisabledDebugAndManualOverridesNeverReachEngine() {
        RecommendationService service = service(false);
        for (String key : new String[] {"exp", "chain", "renderer"}) {
            Request request = new Request();
            request.set("debug", "true");
            request.set(key, "value");
            assertEquals(ApiCode.DEBUG_DISABLED, service.recommend(request).getCode());
            assertNull(request.get("launcher_version", null));
        }

        verifyNoInteractions(chains, renderers, handler);
    }

    @Test
    void unknownSceneNeverFallsBack() {
        Request request = new Request();
        request.set("scene", "missing");
        assertEquals(ApiCode.UNKNOWN_SCENE, service(false).recommend(request).getCode());
        verifyNoInteractions(chains, renderers, handler);
    }

    @Test
    void configuredUnknownRendererNeverUsesChainFallback() {
        when(chains.getChain("default")).thenReturn(TestPlans.plan("default", new JsonRenderer()));
        assertEquals(
                ApiCode.CONFIGURATION_ERROR, service(false).recommend(new Request()).getCode());
        verifyNoInteractions(handler);
    }

    @Test
    void capturedTypedTrafficAndOriginalRequestStaySeparate() {
        when(chains.getChain("experimental"))
                .thenReturn(TestPlans.plan("experimental", new JsonRenderer()));
        when(renderers.getRenderer("json_renderer")).thenReturn(new JsonRenderer());
        when(handler.handle(any()))
                .thenAnswer(
                        call -> {
                            EngineInput input = call.getArgument(0);
                            assertEquals(
                                    300,
                                    input.getTraffic().getParameters().getInt("recall_count", 0));
                            assertFalse(input.getOriginalParameters().containsKey("chain"));
                            assertEquals("algo_deep", input.getExecutionOverrides().get("exp"));
                            assertTrue(input.isDebugEnabled());
                            assertThrows(
                                    UnsupportedOperationException.class,
                                    () -> input.getOriginalParameters().clear());

                            return ApiResponse.success(List.of(), Map.of(), null);
                        });
        Request request = new Request();
        request.set("uid", "user");
        request.set("debug", "true");
        request.set("exp", "algo_deep");
        assertEquals(ApiCode.OK, service(true).recommend(request).getCode());
        verify(handler).handle(any());
    }

    private TrafficSplitter mockedTraffic(Map<String, Object> params) {
        TrafficSplitter traffic = mock(TrafficSplitter.class);
        when(traffic.split(any(), isNull()))
                .thenReturn(
                        new TrafficResult(
                                "demo",
                                "SUCCESS",
                                "v1",
                                new ParameterSnapshot(params, Map.of()),
                                List.of(),
                                null,
                                null,
                                false));

        return traffic;
    }

    @Test
    void missingRendererUsesChainRendererButEmptyConfiguredRendererFails() {

        Renderer renderer = new JsonRenderer();
        when(chains.getChain("default")).thenReturn(TestPlans.plan("default", renderer));
        when(handler.handle(any())).thenReturn(ApiResponse.success(List.of(), Map.of(), null));
        RecommendationService service =
                new RecommendationService(
                        mockedTraffic(Map.of("chain", "default")),
                        chains,
                        renderers,
                        handler,
                        false);
        assertEquals(ApiCode.OK, service.recommend(new Request()).getCode());
        verify(handler).handle(argThat(input -> input.getRenderer() == renderer));
        service =
                new RecommendationService(
                        mockedTraffic(Map.of("chain", "default", "renderer", "")),
                        chains,
                        renderers,
                        handler,
                        false);
        assertEquals(ApiCode.CONFIGURATION_ERROR, service.recommend(new Request()).getCode());
    }

    @Test
    void unknownDebugOverrideIsClientErrorAndMalformedConfigIsServerError() {
        Request request = new Request();
        request.set("debug", "true");
        request.set("chain", "missing");
        assertEquals(ApiCode.UNKNOWN_OVERRIDE, service(true).recommend(request).getCode());
        assertEquals(
                ApiCode.CONFIGURATION_ERROR, service(false).recommend(new Request()).getCode());
    }

    @Test
    void unknownInputsAndInvalidProtocolValuesAreRejectedBeforeAllocation() {
        RecommendationService service = service(false);
        for (Map<String, String> params :
                List.of(
                        Map.of("user_id", "u"),
                        Map.of("unknown", "x"),
                        Map.of("country", "US"),
                        Map.of("user_age_days", "1"),
                        Map.of("debug", "1"),
                        Map.of("limit", "+1"))) {
            Request request = new Request();
            params.forEach(request::set);
            assertEquals(ApiCode.INVALID_REQUEST, service.recommend(request).getCode());
        }

        verifyNoInteractions(chains, renderers, handler);
    }
}
