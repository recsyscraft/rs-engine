package org.recsyscraft.recommender.online;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.recsyscraft.recommender.recall.RecallItem;
import org.recsyscraft.recommender.recall.RecallRequest;
import org.recsyscraft.recommender.recall.RecallSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

@Component
@Profile("online")
public class MilvusVectorSource implements RecallSource {

    private final HttpClient client = HttpClient.newHttpClient();
    private final ObjectMapper json;
    private final URI searchUri;
    private final String collection;
    private final String token;

    public MilvusVectorSource(ObjectMapper json,
            @Value("${rsengine.online.milvus-url:http://localhost:19530}") String url,
            @Value("${rsengine.online.milvus-collection:ml1m_movie_content_v1}") String collection,
            @Value("${rsengine.online.milvus-token:}") String token) {
        this.json = json;
        this.searchUri = URI.create(url.replaceFirst("/+$", "") + "/v2/vectordb/entities/search");
        this.collection = collection;
        this.token = token;
    }

    @Override
    public String getName() {
        return "milvus_vector";
    }

    // Coordinate order and era weight must match feeder/milvus/load_movie_vectors.py.
    private static List<Double> profileVector(Map<String, Object> profile) {
        Object rawPreferences = profile.get("genre_pref");
        Map<?, ?> preferences =
                rawPreferences instanceof Map<?, ?> ? (Map<?, ?>) rawPreferences : Map.of();
        List<Double> vector = new ArrayList<>();
        for (String genre : MovieFeatureMapper.GENRES) {
            Object value = preferences.get(genre);
            double weight = value instanceof Number ? ((Number) value).doubleValue() : 0.0;
            vector.add(Double.isFinite(weight) ? Math.max(0.0, weight) : 0.0);
        }

        Set<String> eras = MovieFeatureMapper.strings(profile.getOrDefault("fav_eras", List.of()));
        for (int year = 1930; year <= 2010; year += 10) {
            vector.add(eras.contains(year + "s") ? 0.25 : 0.0);
        }
        return vector;
    }

    @Override
    public List<RecallItem> recall(RecallRequest request) throws Exception {
        List<Double> vector = profileVector(request.getProfile());
        if (request.getSize() == 0 || vector.stream().allMatch(weight -> weight == 0.0)) {
            return List.of();
        }

        Map<String, Object> body = new HashMap<>(Map.of("collectionName",
                collection,
                "data",
                List.of(vector),
                "annsField",
                "vector",
                "limit",
                request.getSize(),
                "outputFields",
                List.of("popularity_score"),
                "searchParams",
                Map.of("metricType", "COSINE")));
        if (!request.getExcludedIds().isEmpty()) {
            body.put("filter",
                    "movie_id not in " + json.writeValueAsString(request.getExcludedIds()));
        }

        String payload = json.writeValueAsString(body);
        request.getDeadline().check();
        var httpRequest = HttpRequest.newBuilder(searchUri)
                .header("Content-Type", "application/json")
                .timeout(Duration.ofNanos(Math.max(1, request.getDeadline().remainingNanos())))
                .POST(HttpRequest.BodyPublishers.ofString(payload));
        if (!token.isBlank()) {
            httpRequest.header("Authorization", "Bearer " + token);
        }

        var future = client.sendAsync(httpRequest.build(), HttpResponse.BodyHandlers.ofString());
        try {
            var response = future.get(request.getDeadline().remainingNanos(), TimeUnit.NANOSECONDS);
            request.getDeadline().check();
            if (response.statusCode() != 200) {
                throw new IOException(
                        "Milvus vector search returned HTTP " + response.statusCode());
            }

            JsonNode result = json.readTree(response.body());
            JsonNode hits = result.path("data");
            if (result.path("code").asInt(-1) != 0 || !hits.isArray()) {
                throw new IOException("Milvus vector search failed");
            }

            List<RecallItem> items = new ArrayList<>();
            for (JsonNode hit : hits) {
                // Milvus REST v2 returns the primary key under its own field name ("movie_id");
                // older responses used "id", so accept both.
                String id = hit.hasNonNull("movie_id") ? hit.path("movie_id").asText()
                        : hit.path("id").asText();
                JsonNode score = hit.path("distance");
                JsonNode popularity = hit.path("popularity_score");
                if (id.isBlank() || !score.isNumber() || !popularity.isNumber() || !Double.isFinite(
                        popularity.doubleValue())) {
                    throw new IOException("Invalid Milvus vector search hit");
                }

                items.add(new RecallItem(id,
                        score.doubleValue(),
                        Map.of("popularity_score", popularity.doubleValue())));
            }
            return items;
        } finally {
            if (!future.isDone()) {
                future.cancel(true);
            }
        }
    }
}
