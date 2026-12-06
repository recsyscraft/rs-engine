package org.recsyscraft.recommender.online;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.recsyscraft.recommender.engine.Execution;
import org.recsyscraft.recommender.engine.ExecutionContext;
import org.recsyscraft.recommender.engine.Processor;
import org.recsyscraft.recommender.engine.Request;
import org.recsyscraft.recommender.engine.Result;
import org.recsyscraft.recommender.engine.TestPlans;
import org.recsyscraft.recommender.model.Document;

import java.io.BufferedReader;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Optional real MovieLens data + C++ gRPC inference check; feature/recall remain test adapters. */
@EnabledIfEnvironmentVariable(named = "MOVIELENS_INTEGRATION", matches = "1")
class MovieLensIntegrationTest {

    @TempDir Path temporary;

    @Test
    void movieLensRowsMatchOfflineAndRealModelRanksUnseenMovies() throws Exception {
        ObjectMapper json = new ObjectMapper();
        Path data = Path.of(System.getenv("MOVIELENS_DATA_PATH")).toAbsolutePath();
        Path binary = Path.of(System.getenv("PREDICTION_BINARY")).toAbsolutePath();
        Map<String, Map<String, Object>> users =
                read(json, data.resolve("users_profile.jsonl"), "user_id");
        Map<String, Map<String, Object>> movies =
                read(json, data.resolve("movie_stats.jsonl"), "movie_id");
        assertEquals(6040, users.size());
        assertEquals(3883, movies.size());
        var golden = json.readTree(Path.of(System.getenv("MOVIELENS_GOLDEN")).toFile());
        for (var row : golden) {
            var actual =
                    MovieFeatureMapper.row(
                            users.get(row.get("uid").asText()), movies.get(row.get("id").asText()));
            for (int i = 0; i < 32; i++) {
                assertEquals((float) row.get("features").get(i).asDouble(), actual.get(i));
            }
        }

        Path manifest = temporary.resolve("models.json");
        json.writeValue(
                manifest.toFile(),
                Map.of(
                        "models",
                        List.of(
                                Map.of(
                                        "name",
                                        "movie_gbdt",
                                        "version",
                                        "ml1m-v1",
                                        "backend",
                                        "gbdt",
                                        "default",
                                        true,
                                        "artifact",
                                        data.resolve("model.txt").toString(),
                                        "schema",
                                        data.resolve("feature_names.json").toString()))));
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }

        Process server =
                new ProcessBuilder(binary.toString(), manifest.toString(), "127.0.0.1:" + port)
                        .redirectErrorStream(true)
                        .redirectOutput(temporary.resolve("prediction.log").toFile())
                        .start();
        GrpcClients clients = new GrpcClients();
        try {
            PredictionClient prediction = null;
            for (int i = 0; i < 30 && prediction == null; i++) {
                try {
                    prediction =
                            clients.predictionClient(
                                    "localhost:" + port,
                                    "movie_gbdt",
                                    "ml1m-v1",
                                    1000,
                                    "high_rating_probability",
                                    new MovieFeatureMapper());
                } catch (io.grpc.StatusRuntimeException ex) {
                    if (!server.isAlive()) {
                        throw new IllegalStateException(
                                Files.readString(temporary.resolve("prediction.log")), ex);
                    }

                    Thread.sleep(100);
                }
            }

            assertNotNull(prediction);
            MovieLensHistory history = new MovieLensHistory(json, data.toString());
            FeatureClient feature =
                    (uid, ids, version, trace, deadline) -> {
                        Map<String, Map<String, Object>> fields = new LinkedHashMap<>();
                        if (!uid.isEmpty() && users.containsKey(uid)) {
                            fields.put(uid, users.get(uid));
                        }

                        ids.forEach(
                                id -> {
                                    if (movies.containsKey(id)) {
                                        fields.put(id, movies.get(id));
                                    }
                                });

                        return fields;
                    };
            Processor recall =
                    new Processor() {

                        public String getName() {
                            return "fixture_recall";
                        }

                        public int process(ExecutionContext context, Result result) {
                            movies.entrySet().stream()
                                    .filter(e -> !context.getRecallExclusions().contains(e.getKey()))
                                    .sorted(
                                            Comparator
                                                    .<Map.Entry<String, Map<String, Object>>>
                                                            comparingDouble(
                                                                    e ->
                                                                            FeatureValues
                                                                                    .number(
                                                                                            e
                                                                                                    .getValue(),
                                                                                            "popularity_score"))
                                                    .reversed())
                                    .limit(1000)
                                    .forEach(e -> result.appendDoc(new Document(e.getKey())));
                            result.setTotalHits(result.getHits());

                            return 0;
                        }
                    };
            Request request = new Request();
            request.getParams().put("uid", "u_1");
            Execution execution =
                    new Execution(
                            TestPlans.plan(
                                    List.of(
                                            new UserProfileFetchingProcessor(
                                                    feature, history, "v1"),
                                            new RerankingProcessor(),
                                            new RankingProcessor(prediction, new MovieFeatureMapper()),
                                            new FeatureFetchingProcessor(
                                                    feature, new MovieFeatureMapper()),
                                            recall)));
            ExecutionContext context = new ExecutionContext(request, execution);
            Result result = new Result();
            assertEquals(0, execution.execute(context, result));
            assertEquals(200, result.getHits());
            assertEquals(1000, result.getTotalHits());
            for (Document doc : result.getDocumentList()) {
                assertFalse(history.excludedItems("u_1").contains(doc.getId()));
                assertTrue(doc.getScore() >= 0 && doc.getScore() <= 1);
            }

            System.out.println(
                    "MovieLens: 6040 users, 3883 movies, 1000 candidates -> 200; real C++ gRPC"
                        + " model ml1m-v1");
        } finally {
            clients.close();
            server.destroy();
            if (!server.waitFor(2, TimeUnit.SECONDS)) {
                server.destroyForcibly();
                server.waitFor(2, TimeUnit.SECONDS);
            }
        }
    }

    private Map<String, Map<String, Object>> read(ObjectMapper json, Path path, String key)
            throws IOException {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        try (BufferedReader reader = Files.newBufferedReader(path)) {
            String line;
            while ((line = reader.readLine()) != null) {
                Map<String, Object> fields =
                        json.readValue(line, new TypeReference<Map<String, Object>>() {});
                out.put((String) fields.get(key), fields);
            }
        }

        return out;
    }
}
