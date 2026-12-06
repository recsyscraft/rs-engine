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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@Component
@Profile("online")
public class EsTagSource implements RecallSource {

    private final HttpClient client = HttpClient.newHttpClient();
    private final ObjectMapper json;
    private final URI searchUri;
    private final String apiKey;

    public EsTagSource(ObjectMapper json,
            @Value("${rsengine.online.es-url:http://localhost:9200}") String url,
            @Value("${rsengine.online.es-tag-index:ml1m-movie-tags-v1}") String index,
            @Value("${rsengine.online.es-api-key:}") String apiKey) {
        this.json = json;
        this.searchUri = URI.create(url.replaceFirst("/+$", "") + "/" + index
                + "/_search?allow_partial_search_results=false");
        this.apiKey = apiKey;
    }

    @Override
    public String getName() {
        return "es_tag";
    }

    @Override
    public List<RecallItem> recall(RecallRequest request) throws Exception {
        Object rawTags = request.getProfile().get("top_genres");
        if (rawTags == null || request.getSize() == 0) {
            return List.of();
        }

        var tags = MovieFeatureMapper.strings(rawTags).stream()
                .map(MovieFeatureMapper::canonicalGenre).distinct().collect(Collectors.toList());
        if (tags.isEmpty()) {
            return List.of();
        }

        var matches = tags.stream().map(tag -> Map.of("constant_score",
                        Map.of("filter", Map.of("term", Map.of("tags", tag)))))
                .collect(Collectors.toList());
        Map<String, Object> query = new LinkedHashMap<>();
        query.put("should", matches);
        query.put("minimum_should_match", 1);
        if (!request.getExcludedIds().isEmpty()) {
            query.put("must_not", Map.of("ids", Map.of("values", request.getExcludedIds())));
        }

        String body = json.writeValueAsString(Map.of("size",
                request.getSize(),
                "track_total_hits",
                false,
                "_source",
                List.of("popularity_score"),
                "query",
                Map.of("bool", query),
                "sort",
                List.of("_score", Map.of("popularity_score", "desc"), "movie_id")));
        request.getDeadline().check();
        var httpRequest = HttpRequest.newBuilder(searchUri)
                .header("Content-Type", "application/json")
                .timeout(Duration.ofNanos(Math.max(1, request.getDeadline().remainingNanos())))
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (!apiKey.isBlank()) {
            httpRequest.header("Authorization", "ApiKey " + apiKey);
        }

        var future = client.sendAsync(httpRequest.build(), HttpResponse.BodyHandlers.ofString());
        try {
            var response = future.get(request.getDeadline().remainingNanos(), TimeUnit.NANOSECONDS);
            request.getDeadline().check();
            if (response.statusCode() != 200) {
                throw new IOException("ES tag search returned HTTP " + response.statusCode());
            }

            JsonNode result = json.readTree(response.body());
            JsonNode hits = result.path("hits").path("hits");
            if (result.path("timed_out").asBoolean() || !hits.isArray()) {
                throw new IOException("Incomplete ES tag search response");
            }

            List<RecallItem> items = new ArrayList<>();
            for (JsonNode hit : hits) {
                String id = hit.path("_id").asText();
                JsonNode score = hit.path("_score");
                JsonNode popularity = hit.path("_source").path("popularity_score");
                if (id.isBlank() || !score.isNumber() || !popularity.isNumber() || !Double.isFinite(
                        popularity.doubleValue())) {
                    throw new IOException("Invalid ES tag search hit");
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
