package org.recsyscraft.recommender.demo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.recsyscraft.recommender.application.RecommendationService;
import org.recsyscraft.recommender.configuration.ConfigLoader;
import org.recsyscraft.recommender.contracts.ApiCode;
import org.recsyscraft.recommender.contracts.ApiResponse;
import org.recsyscraft.recommender.contracts.ParamSource;
import org.recsyscraft.recommender.contracts.RecommendedItem;
import org.recsyscraft.recommender.engine.ChainFactory;
import org.recsyscraft.recommender.engine.ChainHandler;
import org.recsyscraft.recommender.engine.ProcessorFactory;
import org.recsyscraft.recommender.engine.RenderFactory;
import org.recsyscraft.recommender.engine.Request;
import org.recsyscraft.recommender.traffic.TrafficSplitter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@SpringBootTest(classes = org.recsyscraft.recommender.application.RsEngineApplication.class)
@ActiveProfiles("demo")
@AutoConfigureMockMvc
class MovieDemoIntegrationTest {

    @Autowired MockMvc mvc;

    @Autowired RecommendationService service;

    @Autowired MovieDataset data;

    @Autowired ProcessorFactory processors;

    @Autowired RenderFactory renderers;

    @Autowired ChainHandler handler;

    @Autowired TrafficSplitter splitter;

    @TempDir Path directory;

    ApiResponse recommend(String uid, String exp, int limit) {
        Request request = new Request();
        if (uid != null) {
            request.set("uid", uid);
        }

        if (exp != null) {
            request.set("debug", "true");
            request.set("exp", exp);
        }

        request.set("limit", Integer.toString(limit));

        return service.recommend(request);
    }

    List<String> ids(ApiResponse response) {
        assertEquals(ApiCode.OK, response.getCode());
        List<String> ids = new ArrayList<>();
        response.getData().getItems().forEach(item -> ids.add(item.getId()));

        return ids;
    }

    @Test
    void allUsersGetDeterministicUniqueUnratedMoviesWithinLimit() {
        for (int user = 1; user <= 10; user++) {
            for (String exp : List.of("movie_control", "movie_personalized", "movie_popular")) {
                String uid = "u_" + user;
                ApiResponse first = recommend(uid, exp, 20), second = recommend(uid, exp, 20);
                List<String> ids = ids(first);
                assertFalse(ids.isEmpty());
                assertEquals(ids, ids(second));
                assertEquals(new HashSet<>(ids).size(), ids.size());
                assertTrue(ids.size() <= 20);
                assertTrue(Collections.disjoint(data.rated(uid), ids));
                assertEquals(Math.min(20, 50 - data.rated(uid).size()), ids.size());
                List<RecommendedItem> items = first.getData().getItems();
                for (int i = 0; i < items.size(); i++) {
                    RecommendedItem item = items.get(i);
                    assertTrue(Double.isFinite(item.getScore()));
                    assertTrue(item.getScore() >= 0 && item.getScore() <= 1);
                    assertEquals(Set.of("title", "genres", "year"), item.getFields().keySet());
                    assertEquals(item.getScore(), second.getData().getItems().get(i).getScore());
                    if (i > 0) {
                        assertTrue(items.get(i - 1).getScore() >= item.getScore());
                    }
                }
            }
        }
    }

    @Test
    void preferenceChangesAreGroundedInCompleteRatingsAndGenreRules() {
        ApiResponse scifi = recommend("u_1", "movie_personalized", 3);
        ApiResponse romance = recommend("u_2", "movie_personalized", 3);
        assertEquals("m_012", ids(scifi).get(0));
        assertEquals("m_027", ids(romance).get(0));
        assertTrue(data.movie(ids(scifi).get(0)).genres().contains("Sci-Fi"));
        assertTrue(data.movie(ids(romance).get(0)).genres().contains("Romance"));
        assertTrue(
                data.preference("u_1", data.movie("m_012"))
                        > data.preference("u_1", data.movie("m_027")));
        assertTrue(
                data.preference("u_2", data.movie("m_027"))
                        > data.preference("u_2", data.movie("m_012")));
    }

    @Test
    void popularAndPersonalizedStrategiesProduceExplainableDifferences() {
        ApiResponse popular = recommend("u_1", "movie_popular", 3);
        ApiResponse personalized = recommend("u_1", "movie_personalized", 3);
        assertEquals("m_016", ids(popular).get(0));
        assertNotEquals(ids(popular), ids(personalized));
        @SuppressWarnings("unchecked")
        Map<String, Object> explanation =
                (Map<String, Object>) personalized.getDebug().get("movie_demo");
        assertEquals(data.version(), explanation.get("data_version"));
        assertEquals(43, explanation.get("rated_filtered"));
        assertEquals(7, explanation.get("eligible"));
        double weight = (double) explanation.get("preference_weight");
        for (RecommendedItem item : personalized.getData().getItems()) {
            assertEquals(
                    weight * data.preference("u_1", data.movie(item.getId()))
                            + (1 - weight) * data.popularity(item.getId()),
                    item.getScore(),
                    1e-12);
        }
    }

    @Test
    void naturalAssignmentsAreStableAndEmptyControlKeepsLaunchSources() {
        ApiResponse first = recommend("u_1", null, 3), again = recommend("u_1", null, 3);
        assertEquals(first.getMeta().get("experiment_ids"), again.getMeta().get("experiment_ids"));
        assertEquals(ids(first), ids(again));
        assertEquals(false, first.getMeta().get("forced"));
        ApiResponse control = recommend("u_1", "movie_control", 3);
        assertEquals(List.of("movie_control"), control.getMeta().get("experiment_ids"));
        assertEquals(true, control.getMeta().get("forced"));
        @SuppressWarnings("unchecked")
        Map<String, ParamSource> sources =
                (Map<String, ParamSource>) control.getDebug().get("parameter_sources");
        assertEquals(ParamSource.Type.LAUNCH_LAYER, sources.get("preference_weight").getType());
        @SuppressWarnings("unchecked")
        Map<String, ParamSource> treatmentSources =
                (Map<String, ParamSource>)
                        recommend("u_1", "movie_personalized", 3)
                                .getDebug()
                                .get("parameter_sources");
        assertEquals(
                ParamSource.Type.EXPERIMENT, treatmentSources.get("preference_weight").getType());
    }

    @Test
    void anonymousAndUnknownUsersUsePopularityWithHonestCandidateCounts() {
        ApiResponse anonymous = recommend(null, null, 20),
                unknown = recommend("unknown", "movie_popular", 20);
        assertEquals(20, ids(anonymous).size());
        assertEquals(15, ids(unknown).size());
        assertEquals(ids(anonymous).subList(0, 15), ids(unknown));
        ApiResponse insufficient = recommend("u_1", "movie_personalized", 20);
        assertEquals(7, ids(insufficient).size());
        assertEquals(2, ids(recommend("u_1", "movie_personalized", 2)).size());
    }

    @Test
    void multiSourceSceneExercisesManagerAndTypedExperimentQuota() throws Exception {
        mvc.perform(
                        get("/recommend")
                                .param("uid", "u_1")
                                .param("scene", "movies_multi")
                                .param("debug", "true")
                                .param("exp", "multi_control"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(7))
                .andExpect(jsonPath("$.debug.recall_events.length()").value(2))
                .andExpect(jsonPath("$.debug.recall_events[0].status").value("OK"));
        mvc.perform(
                        get("/recommend")
                                .param("uid", "u_1")
                                .param("scene", "movies_multi")
                                .param("debug", "true")
                                .param("exp", "preference_only"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.debug.recall_events.length()").value(1))
                .andExpect(
                        jsonPath("$.debug.parameter_sources.popular_enabled.type")
                                .value("EXPERIMENT"));
    }

    @Test
    void httpReturnsMovieFieldsAndControlledDiagnostics() throws Exception {
        mvc.perform(get("/recommend").param("uid", "u_1").param("limit", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.scene").value("movies"))
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.items[0].title").isString())
                .andExpect(jsonPath("$.data.items[0].genres").isArray())
                .andExpect(jsonPath("$.debug").doesNotExist());
        mvc.perform(
                        get("/recommend")
                                .param("uid", "u_1")
                                .param("debug", "true")
                                .param("exp", "movie_personalized"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.debug.movie_demo.rated_filtered").value(43))
                .andExpect(jsonPath("$.debug.movie_demo.returned").value(7))
                .andExpect(jsonPath("$.debug.assignments[0].bucket").isEmpty());
        mvc.perform(get("/recommend").param("exp", "movie_personalized"))
                .andExpect(status().isForbidden());
    }

    @Test
    void launchReloadChangesEmptyControlWhileTreatmentKeepsItsOverride() throws Exception {
        Path source = Path.of("src/main/resources/movie-demo");
        try (java.util.stream.Stream<Path> paths = Files.walk(source)) {
            for (Path path : (Iterable<Path>) paths::iterator) {
                Path target = directory.resolve(source.relativize(path));
                if (Files.isDirectory(path)) {
                    Files.createDirectories(target);
                } else if (path.toString().endsWith(".json")) {
                    Files.copy(path, target);
                }
            }
        }

        ConfigLoader loader =
                new ConfigLoader(
                        processors,
                        renderers,
                        directory.toString(),
                        directory.resolve("chains").toString());
        loader.reload();
        RecommendationService isolated =
                new RecommendationService(
                        splitter,
                        new ChainFactory(processors, renderers),
                        renderers,
                        handler,
                        true);
        org.springframework.test.util.ReflectionTestUtils.setField(
                isolated, "configurations", loader);
        Request before = new Request();
        before.set("uid", "u_1");
        before.set("debug", "true");
        before.set("exp", "movie_control");
        List<String> original = ids(isolated.recommend(before));
        Path launch = directory.resolve("exp/baseline.json");
        JsonNode baseline = new ObjectMapper().readTree(Files.readString(launch));
        ((com.fasterxml.jackson.databind.node.ObjectNode)
                        baseline.path("experiments").get(0).path("params"))
                .put("preference_weight", 0.0);
        Files.writeString(launch, baseline.toString());
        loader.reload();
        Request after = new Request();
        after.set("uid", "u_1");
        after.set("debug", "true");
        after.set("exp", "movie_control");
        ApiResponse updated = isolated.recommend(after);
        assertNotEquals(original, ids(updated));
        assertEquals("m_016", ids(updated).get(0));
        Request treatment = new Request();
        treatment.set("uid", "u_1");
        treatment.set("debug", "true");
        treatment.set("exp", "movie_personalized");
        assertEquals("m_012", ids(isolated.recommend(treatment)).get(0));
    }
}
