package org.recsyscraft.recommender.online;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.anyMap;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.recsyscraft.recommender.engine.ChainFactory;
import org.recsyscraft.recommender.engine.ChainNode;
import org.recsyscraft.recommender.engine.ChainPlan;
import org.recsyscraft.recommender.engine.EngineInput;
import org.recsyscraft.recommender.engine.Execution;
import org.recsyscraft.recommender.engine.ExecutionContext;
import org.recsyscraft.recommender.engine.Processor;
import org.recsyscraft.recommender.engine.ProcessorFactory;
import org.recsyscraft.recommender.engine.RenderFactory;
import org.recsyscraft.recommender.engine.Request;
import org.recsyscraft.recommender.engine.Result;
import org.recsyscraft.recommender.engine.TestPlans;
import org.recsyscraft.recommender.model.Document;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

class OnlineChainTest {

    @TempDir Path dir;

    static Map<String, Object> user() {
        Map<String, Object> prefs = new LinkedHashMap<>();
        MovieFeatureMapper.GENRES.forEach(g -> prefs.put(g, g.equals("Drama") ? 0.75 : 0.0));

        return Map.of(
                "age_bucket",
                25,
                "gender",
                "M",
                "rated_count",
                80,
                "avg_rating",
                3.5,
                "genre_pref",
                prefs,
                "top_genres",
                List.of("Drama"),
                "fav_eras",
                List.of("1990s"));
    }

    static Map<String, Object> movie() {
        return Map.of(
                "year",
                1995,
                "rating_count",
                100,
                "avg_rating",
                4.0,
                "rating_stddev",
                0.5,
                "popularity_score",
                0.8,
                "genres",
                List.of("Drama", "Drama", "Comedy"),
                "title",
                "Example");
    }

    Processor recall(java.util.function.BiConsumer<ExecutionContext, Result> action) {
        return new Processor() {

            public String getName() {
                return "recall";
            }

            public int process(ExecutionContext context, Result result) {
                action.accept(context, result);

                return 0;
            }
        };
    }

    ExecutionContext context(List<Processor> processors, String uid) {
        Request request = new Request();
        request.getParams().put("uid", uid);

        return new ExecutionContext(request, new Execution(TestPlans.plan(processors)));
    }

    PredictionClient prediction() {
        PredictionClient client = mock(PredictionClient.class);
        when(client.contract())
                .thenReturn(
                        new PredictionClient.Contract(
                                "movie_gbdt", "ml1m-v1", MovieFeatureMapper.NAMES, 1000));

        return client;
    }

    @Test
    void mappingMatchesTrainingWithDistinctGenresAndYearNull() {
        List<Float> row = MovieFeatureMapper.row(user(), movie());
        assertEquals(32, row.size());
        assertEquals(1f, row.get(1));
        assertEquals(0.75f, row.get(11));
        assertEquals(1f, row.get(27));
        assertEquals(0.5f, row.get(28));
        assertEquals(0.75f, row.get(29));
        assertEquals(-0.5f, row.get(30));
        assertEquals(1f, row.get(31));
        Map<String, Object> film = new HashMap<>(movie());
        film.put("year", null);
        film.put("genres", List.of());
        row = MovieFeatureMapper.row(user(), film);
        assertEquals(0f, row.get(22));
        assertEquals(0f, row.get(28));
        assertEquals(0f, row.get(31));
    }

    @Test
    void malformedAndOverflowFeaturesFail() {
        Map<String, Object> film = new HashMap<>(movie());
        film.put("avg_rating", "4");
        assertThrows(IllegalArgumentException.class, () -> MovieFeatureMapper.row(user(), film));
        film.put("avg_rating", Double.MAX_VALUE);
        assertThrows(IllegalArgumentException.class, () -> MovieFeatureMapper.row(user(), film));
    }

    @Test
    void completeHistoryIncludesOldRatingsAndIsImmutable() throws Exception {
        Files.writeString(
                dir.resolve("ratings.jsonl"),
                "{\"user_id\":\"u_1\",\"movie_id\":\"old\"}\n"
                    + "{\"user_id\":\"u_1\",\"movie_id\":\"new\"}\n");
        MovieLensHistory history = new MovieLensHistory(new ObjectMapper(), dir.toString());
        assertEquals(Set.of("old", "new"), history.excludedItems("u_1"));
        assertThrows(
                UnsupportedOperationException.class, () -> history.excludedItems("u_1").add("x"));
    }

    @Test
    void fullChainFetchesProfileBeforeRecallThenFeaturesPredictsAndTruncates() throws Exception {
        Files.writeString(
                dir.resolve("ratings.jsonl"), "{\"user_id\":\"u_1\",\"movie_id\":\"old\"}\n");
        List<String> events = new ArrayList<>();
        FeatureClient feature =
                (uid, ids, version, trace, deadline) -> {
                    events.add(ids.isEmpty() ? "profile" : "features");
                    if (ids.isEmpty()) {
                        return Map.of(uid, user());
                    }

                    Map<String, Map<String, Object>> out = new LinkedHashMap<>();
                    ids.forEach(id -> out.put(id, movie()));

                    return out;
                };
        PredictionClient prediction = prediction();
        when(prediction.predict(anyString(), anyString(), anyMap(), any()))
                .thenAnswer(
                        call -> {
                            events.add("predict");
                            Map<String, List<Float>> rows = call.getArgument(2);
                            Map<String, Double> scores = new HashMap<>();
                            rows.keySet()
                                    .forEach(
                                            id ->
                                                    scores.put(
                                                            id,
                                                            Double.parseDouble(id.substring(1))
                                                                    / 300));

                            return scores;
                        });
        var ctx =
                context(
                        List.of(
                                new UserProfileFetchingProcessor(
                                        feature,
                                        new MovieLensHistory(new ObjectMapper(), dir.toString()),
                                        "v1"),
                                new RerankingProcessor(),
                                new RankingProcessor(prediction, new MovieFeatureMapper()),
                                new FeatureFetchingProcessor(feature, new MovieFeatureMapper()),
                                recall(
                                        (c, r) -> {
                                            events.add("recall");
                                            assertTrue(c.getRecallExclusions().contains("old"));
                                            for (int i = 0; i < 250; i++) {
                                                r.appendDoc(new Document("m" + i));
                                            }

                                            r.setTotalHits(250);
                                        })),
                        "u_1");
        ctx = spy(ctx);
        doReturn(true).when(ctx).isDebugEnabled();
        Result result = new Result();
        assertEquals(0, ctx.getExecution().execute(ctx, result));
        Map<?, ?> rankingDebug =
                (Map<?, ?>) result.getDocumentList().get(0).getFields().get("ranking_debug");
        assertEquals(false, rankingDebug.get("fallback"));
        Map<?, ?> actualFeatures = (Map<?, ?>) rankingDebug.get("features");
        List<Float> inputRow =
                OnlineState.get(ctx).rows.get(result.getDocumentList().get(0).getId());
        for (int i = 0; i < MovieFeatureMapper.NAMES.size(); i++) {
            assertEquals(inputRow.get(i), actualFeatures.get(MovieFeatureMapper.NAMES.get(i)));
        }
        assertEquals(List.of("profile", "recall", "features", "predict"), events);
        assertEquals(200, result.getHits());
        assertEquals("m249", result.getDocumentList().get(0).getId());
        assertEquals(250, result.getTotalHits());
        assertEquals(249.0 / 300, result.getDocumentList().get(0).getScore());
    }

    @Test
    void missingProfileUsesPopularityAndSkipsPrediction() {
        PredictionClient client = prediction();
        var ctx =
                context(
                        List.of(
                                new RankingProcessor(client, new MovieFeatureMapper()),
                                new FeatureFetchingProcessor(
                                        (u, ids, v, t, d) -> Map.of("a", movie()),
                                        new MovieFeatureMapper()),
                                recall((c, r) -> r.appendDoc(new Document("a")))),
                        "");
        ctx.setProperty(OnlineState.class.getName(), new OnlineState("", "v1", null));
        Result result = new Result();
        ctx.getExecution().execute(ctx, result);
        assertEquals(0.8, result.getDocumentList().get(0).getScore());
        verify(client, never()).predict(any(), any(), any(), any());
    }

    @Test
    void missingMovieIsRemovedAndMarksDegraded() {
        var ctx =
                context(
                        List.of(
                                new FeatureFetchingProcessor(
                                        (u, ids, v, t, d) -> Map.of(), new MovieFeatureMapper()),
                                recall((c, r) -> r.appendDoc(new Document("a")))),
                        "u");
        ctx.setProperty(OnlineState.class.getName(), new OnlineState("u", "v1", user()));
        Result result = new Result();
        ctx.getExecution().execute(ctx, result);
        assertEquals(0, result.getHits());
        assertEquals("missing_movie_features", result.getDegradationReason());
    }

    @Test
    void downstreamErrorDoesNotCallClientsOnUnwind() {
        FeatureClient feature = mock(FeatureClient.class);
        PredictionClient prediction = prediction();
        Processor failure =
                new Processor() {

                    public String getName() {
                        return "fail";
                    }

                    public int process(ExecutionContext c, Result r) {
                        return -9;
                    }
                };
        var ctx =
                context(
                        List.of(
                                new RerankingProcessor(),
                                new RankingProcessor(prediction, new MovieFeatureMapper()),
                                new FeatureFetchingProcessor(feature, new MovieFeatureMapper()),
                                failure),
                        "u");
        assertEquals(-9, ctx.getExecution().execute(ctx, new Result()));
        verifyNoInteractions(feature);
        verify(prediction, never()).predict(any(), any(), any(), any());
    }

    @Test
    void emptyCandidatesSkipBothClients() {
        FeatureClient feature = mock(FeatureClient.class);
        PredictionClient prediction = prediction();
        var ctx =
                context(
                        List.of(
                                new RankingProcessor(prediction, new MovieFeatureMapper()),
                                new FeatureFetchingProcessor(feature, new MovieFeatureMapper()),
                                recall((c, r) -> {})),
                        "u");
        assertEquals(0, ctx.getExecution().execute(ctx, new Result()));
        verifyNoInteractions(feature);
        verify(prediction, never()).predict(any(), any(), any(), any());
    }

    @Test
    void transientPredictionFailureUsesExplicitFallbackButContractErrorsFail() {
        for (io.grpc.Status status :
                List.of(io.grpc.Status.UNAVAILABLE, io.grpc.Status.INVALID_ARGUMENT)) {
            PredictionClient prediction = prediction();
            when(prediction.predict(anyString(), anyString(), anyMap(), any()))
                    .thenThrow(status.asRuntimeException());
            var plan =
                    TestPlans.plan(
                            List.of(
                                    new RankingProcessor(prediction, new MovieFeatureMapper()),
                                    new FeatureFetchingProcessor(
                                            (u, ids, v, t, d) -> Map.of("a", movie()),
                                            new MovieFeatureMapper()),
                                    recall((c, r) -> r.appendDoc(new Document("a")))));
            var traffic =
                    new org.recsyscraft.recommender.contracts.TrafficResult(
                            "online",
                            "SUCCESS",
                            "v1",
                            new org.recsyscraft.recommender.contracts.ParameterSnapshot(
                                    Map.of("serving_fallback_enabled", true), Map.of()),
                            List.of(),
                            null,
                            null,
                            false);
            var input =
                    new EngineInput(
                            new Request(),
                            traffic,
                            plan.getName(),
                            plan,
                            new org.recsyscraft.recommender.renderers.JsonRenderer(),
                            Map.of("uid", "u"),
                            Map.of());
            var ctx = new ExecutionContext(input, new Execution(plan));
            ctx.setProperty(OnlineState.class.getName(), new OnlineState("u", "v1", user()));
            Result result = new Result();
            if (status == io.grpc.Status.UNAVAILABLE) {
                assertEquals(0, ctx.getExecution().execute(ctx, result));
                assertEquals("prediction_rpc_popularity_fallback", result.getDegradationReason());
                assertEquals(0.8, result.getDocumentList().get(0).getScore());
            } else {
                assertThrows(
                        io.grpc.StatusRuntimeException.class,
                        () -> ctx.getExecution().execute(ctx, result));
            }
        }
    }

    @Test
    void publishedOnlineConfigurationResolvesAllSixNodes() {
        // The published chain wires three recall sources; every one needs a registered stub.
        List<org.recsyscraft.recommender.recall.RecallSource> sources = new ArrayList<>();
        for (String name : List.of("redis_popularity", "es_tag", "milvus_vector")) {
            sources.add(
                    new org.recsyscraft.recommender.recall.RecallSource() {

                        public String getName() {
                            return name;
                        }

                        public List<org.recsyscraft.recommender.recall.RecallItem> recall(
                                org.recsyscraft.recommender.recall.RecallRequest r) {
                            return List.of();
                        }
                    });
        }
        var registry =
                new org.recsyscraft.recommender.recall.RecallSourceRegistry(
                        sources, List.of(), 2, 16, 100, 10, 0.2, 30000);
        try {
            List<Processor> processors =
                    List.of(
                            new SnippetProcessor(mock(SnippetClient.class)),
                            new UserProfileFetchingProcessor(
                                    mock(FeatureClient.class), mock(MovieLensHistory.class), "v1"),
                            new RerankingProcessor(),
                            new RankingProcessor(prediction(), new MovieFeatureMapper()),
                            new FeatureFetchingProcessor(
                                    mock(FeatureClient.class), new MovieFeatureMapper()),
                            new org.recsyscraft.recommender.recall.RecallManagerProcessor(
                                    registry));
            var factory =
                    new ChainFactory(
                            new ProcessorFactory(processors),
                            new RenderFactory(
                                    List.of(
                                            new org.recsyscraft.recommender.renderers
                                                    .JsonRenderer())));
            assertEquals(0, factory.loadConfig("classpath:movie-online/chains"));
            assertEquals(6, factory.getChain("movies_online").getNodes().size());
            var scenes = new org.recsyscraft.recommender.traffic.SceneRegistry();
            scenes.load("classpath:movie-online");
        } finally {
            registry.close();
        }
    }

    @Test
    void recallWorkersReceiveFrozenProfileAndBothHistorySets() {
        var source =
                new org.recsyscraft.recommender.recall.RecallSource() {

                    public String getName() {
                        return "source";
                    }

                    public List<org.recsyscraft.recommender.recall.RecallItem> recall(
                            org.recsyscraft.recommender.recall.RecallRequest r) {
                        assertEquals(Set.of("rated", "delivered"), r.getExcludedIds());
                        assertEquals(List.of("Drama"), r.getProfile().get("top_genres"));
                        assertThrows(
                                UnsupportedOperationException.class,
                                () -> r.getProfile().put("x", 1));

                        return List.of(
                                new org.recsyscraft.recommender.recall.RecallItem(
                                        "rated", 1, Map.of()),
                                new org.recsyscraft.recommender.recall.RecallItem(
                                        "new", 0.5, Map.of()));
                    }
                };
        var registry =
                new org.recsyscraft.recommender.recall.RecallSourceRegistry(
                        List.of(source), List.of(), 2, 16, 100, 10, 0.2, 30000);
        try {
            var manager = new org.recsyscraft.recommender.recall.RecallManagerProcessor(registry);
            var plan =
                    new ChainPlan(
                            "online",
                            "test",
                            List.of(
                                    new ChainNode(
                                            manager,
                                            Map.of(
                                                    "max_candidates",
                                                    10,
                                                    "sources",
                                                    List.of(
                                                            Map.of(
                                                                    "name",
                                                                    "source",
                                                                    "size",
                                                                    10,
                                                                    "timeout_ms",
                                                                    1000))))),
                            new org.recsyscraft.recommender.renderers.JsonRenderer());
            var context = new ExecutionContext(new Request(), new Execution(plan));
            context.setRecallProfile(user());
            context.setRecallExclusions(Set.of("rated"));
            context.getPullHistory().add("delivered");
            Result result = new Result();
            assertEquals(0, context.getExecution().execute(context, result));
            assertEquals(
                    List.of("new"),
                    result.getDocumentList().stream()
                            .map(Document::getId)
                            .collect(java.util.stream.Collectors.toList()));
            assertEquals(Set.of("delivered"), context.getPullHistory());
        } finally {
            registry.close();
        }
    }
}
